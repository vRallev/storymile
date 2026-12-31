package software.ralf.storymile.player

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isInstanceOf
import assertk.assertions.isNull
import assertk.assertions.isTrue
import kotlin.test.Test
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.encodeUtf8
import software.ralf.storymile.downloads.DownloadedAudio
import software.ralf.storymile.http.HttpClient
import software.ralf.storymile.http.HttpResponse
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.storage.testing.FakeStorage

class EpisodeByteStoreTest {
  private val chunkSize = EpisodeChunkCache.CHUNK_SIZE.toInt()
  private val url = "https://example.test/episode.mp3"
  private val identity = EpisodeKey(feedUrl = "https://example.test/feed", sourceEpisodeId = "1")

  @Test
  fun `playback and a concurrent seek scan share a lazy download lookup and skip the cache`() =
    runTest {
      val files = FakeStorage()
      val http = TestHttp(data = byteArrayOf(0))
      val lookup = CompletableDeferred<DownloadedAudio>()
      val requests = mutableListOf<EpisodeKey>()
      val store =
        store(
          scope = backgroundScope,
          http = http,
          files = files,
          openAudio = { episode ->
            requests += episode
            lookup.await()
          },
        )
      store.retainEpisode(cacheKey = "episode", episode = identity)
      val playback = store.open(source = url, cacheKey = "episode")
      runCurrent()
      assertThat(requests.isEmpty()).isTrue()

      val prefix = async { checkNotNull(playback.cachedPrefix()) }
      val info = async { playback.info() }
      runCurrent()
      assertThat(requests).isEqualTo(listOf(identity))
      lookup.complete(TestDownloadedFile(byteArrayOf(1, 2, 3, 4)))
      assertThat(info.await())
        .isEqualTo(
          EpisodeByteInfo(length = 4L, contentType = "audio/mpeg", supportsRanges = true),
        )
      assertThat(prefix.await().read(position = 0, maxBytes = 2).toList())
        .isEqualTo(listOf<Byte>(1, 2))
      prefix.await().close()
      assertThat(playback.read(position = 3, maxBytes = 10).toList()).isEqualTo(listOf<Byte>(4))
      assertThat(playback.read(position = 1, maxBytes = 1).toList()).isEqualTo(listOf<Byte>(2))
      assertThat(playback.read(position = 4, maxBytes = 1).isEmpty()).isTrue()
      playback.close()
      assertThat(http.requests.isEmpty()).isTrue()
      assertThat(files.fileContent("episode/0")).isNull()
    }

  @Test
  fun `a stream that goes offline after a download completes reopens on the local file`() =
    runTest {
      var local: DownloadedAudio? = null
      val http =
        TestHttp(
          data = byteArrayOf(1, 2),
          readSize = 1,
          beforeRead = { _, offset ->
            if (offset > 0) {
              error("Offline")
            }
          },
        )
      val store =
        store(
          scope = backgroundScope,
          http = http,
          files = FakeStorage(),
          openAudio = { local },
        )
      store.retainEpisode(cacheKey = "episode", episode = identity)
      val stream = store.open(source = url, cacheKey = "episode")
      assertThat(stream.read(position = 0, maxBytes = 1).toList()).isEqualTo(listOf<Byte>(1))
      local = TestDownloadedFile(byteArrayOf(3, 4))
      assertFailure { stream.read(position = 1, maxBytes = 1) }
        .isInstanceOf<EpisodeRepresentationChangedException>()
      stream.close()

      val reopened = store.open(source = url, cacheKey = "episode")
      assertThat(reopened.read(position = 1, maxBytes = 1).toList()).isEqualTo(listOf<Byte>(4))
      assertThat(http.requests.size).isEqualTo(1)
      reopened.close()
    }

  @Test
  fun `an extensionless download can provide its media type from local bytes`() = runTest {
    val bytes = byteArrayOf(0xff.toByte(), 0xfb.toByte(), 0x90.toByte(), 0x64)
    val file =
      object : DownloadedAudio by TestDownloadedFile(bytes) {
        override val contentType = "application/octet-stream"
      }
    val store =
      store(
        scope = backgroundScope,
        http = TestHttp(data = byteArrayOf()),
        files = FakeStorage(),
        openAudio = { file },
      )
    store.retainEpisode(cacheKey = "episode", episode = identity)
    val playback = store.open(source = "https://example.test/audio", cacheKey = "episode")
    assertThat(playback.info().contentType).isEqualTo("audio/mpeg")
    playback.close()
  }

  @Test
  fun `deleting a download during playback requires a fresh stream before serving more bytes`() =
    runTest {
      val files = FakeStorage()
      val http = TestHttp(data = byteArrayOf(3, 4))
      val file = TestDownloadedFile(byteArrayOf(1, 2))
      val store =
        store(
          scope = backgroundScope,
          http = http,
          files = files,
          openAudio = { file.takeUnless { it.deleted } },
        )
      store.retainEpisode(cacheKey = "episode", episode = identity)
      val playback = store.open(source = url, cacheKey = "episode")
      assertThat(playback.read(position = 0, maxBytes = 1).toList()).isEqualTo(listOf<Byte>(1))
      file.deleted = true
      assertFailure { playback.read(position = 1, maxBytes = 1) }
        .isInstanceOf<EpisodeRepresentationChangedException>()
      assertThat(http.requests.isEmpty()).isTrue()
      playback.close()

      val reopened = store.open(source = url, cacheKey = "episode")
      assertThat(reopened.readExactly(position = 0, size = 2).toList())
        .isEqualTo(listOf<Byte>(3, 4))
      reopened.close()
      assertThat(files.fileContent("episode/0")?.toList()).isEqualTo(listOf<Byte>(3, 4))
    }

  @Test
  fun `closing the reader cancels pending download reads without starting a transfer`() = runTest {
    val http = TestHttp(data = byteArrayOf(0))
    val started = CompletableDeferred<Unit>()
    val file =
      object : DownloadedAudio by TestDownloadedFile(byteArrayOf(1)) {
        override suspend fun read(offset: Long, maxBytes: Int): ByteArray {
          started.complete(Unit)
          awaitCancellation()
        }
      }
    val store =
      store(
        scope = backgroundScope,
        http = http,
        files = FakeStorage(),
        openAudio = { file },
      )
    store.retainEpisode(cacheKey = "episode", episode = identity)
    val playback = store.open(source = url, cacheKey = "episode")
    val read = async { playback.read(position = 0, maxBytes = 1) }
    started.await()
    playback.close()
    assertFailure { read.await() }.isInstanceOf<CancellationException>()
    assertThat(http.requests.isEmpty()).isTrue()
  }

  @Test
  fun `the player can estimate from earlier reads when the episode length becomes known`() =
    runTest {
      val data = mp3TestFrames(50)
      val http = TestHttp(data = data, reportLength = false, readSize = 137)
      val store = store(scope = backgroundScope, http = http, files = FakeStorage())
      val playback = EstimatingEpisodeBytes(store.open(source = url, cacheKey = "episode"))

      assertThat(playback.info().length).isNull()
      assertThat(playback.readExactly(position = 0, size = data.size).contentEquals(data)).isTrue()
      assertThat(playback.estimatedDurationMillis.value).isNull()
      assertThat(playback.read(position = data.size.toLong(), maxBytes = 1).isEmpty()).isTrue()
      assertThat(playback.info().length).isEqualTo(data.size.toLong())
      assertThat(playback.estimatedDurationMillis.value).isEqualTo(1_200L)
      assertThat(http.positions).isEqualTo(listOf(null))
      playback.close()
    }

  @Test
  fun `playback reads the prefetched prefix while the publisher is stalled`() = runTest {
    val data = ByteArray(chunkSize + 16) { offset -> (offset % 251).toByte() }
    val files = FakeStorage()
    val canceled = CompletableDeferred<Unit>()
    val tail = CompletableDeferred<Unit>()
    val http =
      TestHttp(
        data = data,
        onCanceled = { request ->
          if (request.start == null) {
            canceled.complete(Unit)
          }
        },
      ) { _, offset ->
        if (offset >= chunkSize) {
          tail.await()
        }
      }
    val selected = store(scope = backgroundScope, http = http, files = files)
    selected.retainEpisode(cacheKey = "episode", prefetchSource = url)
    runCurrent()
    assertThat(files.fileContent("episode/0")?.size).isEqualTo(chunkSize)

    selected.retainEpisode(cacheKey = "episode", prefetchSource = url)
    runCurrent()
    assertThat(http.positions).isEqualTo(listOf(null))
    assertThat(canceled.isCompleted).isFalse()

    selected.retainEpisode("episode")
    val playback = selected.open(source = url, cacheKey = "episode")
    val prefix = async { playback.read(position = 0, maxBytes = 16) }
    runCurrent()
    assertThat(canceled.isCompleted).isTrue()
    assertThat(prefix.isCompleted).isTrue()
    assertThat(prefix.await().toList()).isEqualTo(data.take(16))

    tail.complete(Unit)
    assertThat(playback.readExactly(position = chunkSize.toLong(), size = 16).toList())
      .isEqualTo(data.takeLast(16))
    playback.close()
    assertThat(http.positions).isEqualTo(listOf(null, chunkSize.toLong()))

    val reopened = store(scope = backgroundScope, http = http, files = files)
    reopened.retainEpisode(cacheKey = "episode", prefetchSource = url)
    runCurrent()
    assertThat(http.positions).isEqualTo(listOf(null, chunkSize.toLong()))
  }

  @Test
  fun `prefetch stops reading an unknown length episode when the cache is full`() = runTest {
    val data = episodeData()
    val files = FakeStorage()
    var reachedEnd = false
    val http =
      TestHttp(data = data, reportLength = false) { _, offset ->
        if (offset == data.size) {
          reachedEnd = true
        }
      }
    val store =
      store(scope = backgroundScope, http = http, files = files, byteLimit = chunkSize.toLong())
    store.retainEpisode(cacheKey = "episode", prefetchSource = url)
    runCurrent()

    assertThat(files.fileContent("episode/0")?.size).isEqualTo(chunkSize)
    assertThat(files.fileContent("episode/1")).isNull()
    assertThat(reachedEnd).isFalse()
  }

  @Test
  fun `an unknown length episode that exactly fills the cache replays offline`() = runTest {
    val data = ByteArray(chunkSize) { it.toByte() }
    val files = FakeStorage()
    val http = TestHttp(data = data, reportLength = false)
    val selected =
      store(scope = backgroundScope, http = http, files = files, byteLimit = data.size.toLong())
    selected.retainEpisode(cacheKey = "episode", prefetchSource = url)
    runCurrent()

    val replay =
      store(scope = backgroundScope, http = http, files = files)
        .open(source = url, cacheKey = "episode")
    assertThat(replay.info().length).isEqualTo(data.size.toLong())
    assertThat(replay.readExactly(position = 0, size = data.size).contentEquals(data)).isTrue()
    assertThat(replay.read(position = data.size.toLong(), maxBytes = 1).isEmpty()).isTrue()
    runCurrent()
    assertThat(http.positions).isEqualTo(listOf(null))
    replay.close()
  }

  @Test
  fun `small reads drain each network packet before fetching the next one`() = runTest {
    val data = ByteArray(13) { it.toByte() }
    val http = TestHttp(data = data, readSize = 5)
    val reader =
      store(scope = backgroundScope, http = http, files = FakeStorage())
        .open(source = url, cacheKey = "episode")

    val first = reader.read(position = 0, maxBytes = 2)
    assertThat(first.toList()).isEqualTo(listOf<Byte>(0, 1))
    first.fill(0)
    assertThat(reader.readExactly(position = 2, size = 11).toList()).isEqualTo(data.drop(2))
    assertThat(reader.read(position = 13, maxBytes = 1).isEmpty()).isTrue()
    reader.close()
  }

  @Test
  fun `serves bytes before the transfer finishes and replays from disk`() = runTest {
    val data = byteArrayOf(1, 2, 3, 4)
    val tail = CompletableDeferred<Unit>()
    val files = FakeStorage()
    val http =
      TestHttp(data, reportLength = false, readSize = 2) { _, offset ->
        if (offset >= 2) {
          tail.await()
        }
      }
    val first =
      store(scope = backgroundScope, http = http, files = files)
        .open(source = url, cacheKey = "episode")

    assertThat(first.read(position = 0, maxBytes = 2).toList()).isEqualTo(listOf<Byte>(1, 2))
    tail.complete(Unit)
    assertThat(first.read(position = 2, maxBytes = 2).toList()).isEqualTo(listOf<Byte>(3, 4))
    assertThat(first.read(position = 4, maxBytes = 2).isEmpty()).isTrue()
    first.close()

    val replay =
      store(scope = backgroundScope, http = http, files = files)
        .open(source = url, cacheKey = "episode")
    assertThat(replay.info().length).isEqualTo(4L)
    assertThat(replay.read(position = 0, maxBytes = 8).contentEquals(data)).isTrue()
    assertThat(http.positions).isEqualTo(listOf(null))
    replay.close()
  }

  @Test
  fun `reads cached audio before the server confirms the representation`() = runTest {
    val data = ByteArray(chunkSize + 16) { offset -> (offset % 251).toByte() }
    val files = FakeStorage()
    val validation = CompletableDeferred<Unit>()
    val http =
      TestHttp(
        data = data,
        beforeResponse = { request ->
          if (request.start != null) {
            validation.await()
          }
        },
      )
    savePrefix(scope = backgroundScope, http = http, files = files)

    val resumed =
      store(scope = backgroundScope, http = http, files = files)
        .open(source = url, cacheKey = "episode")
    val opening = async { resumed.info() to resumed.read(position = 0, maxBytes = 16) }
    runCurrent()
    assertThat(opening.isCompleted).isTrue()
    assertThat(http.positions).isEqualTo(listOf(null, chunkSize.toLong()))
    val (info, prefix) = opening.await()
    assertThat(info.length).isEqualTo(data.size.toLong())
    assertThat(prefix.toList()).isEqualTo(data.take(16))

    val continuation = async { resumed.readExactly(position = chunkSize.toLong(), size = 16) }
    runCurrent()
    assertThat(continuation.isCompleted).isFalse()
    validation.complete(Unit)
    assertThat(continuation.await().toList()).isEqualTo(data.takeLast(16))
    assertThat(http.positions).isEqualTo(listOf(null, chunkSize.toLong()))
    resumed.close()
  }

  @Test
  fun `invalidates a partial copy when the publisher changes its version`() = runTest {
    val replacements =
      listOf(
        TestHttp(data = ByteArray(chunkSize + 8) { 2 }, etag = "\"replacement\""),
        TestHttp(data = ByteArray(chunkSize + 9) { 2 }),
      )
    for (replacement in replacements) {
      val files = FakeStorage()
      val initial = TestHttp(data = ByteArray(chunkSize + 8) { 1 })
      savePrefix(scope = backgroundScope, http = initial, files = files)
      val store = store(scope = backgroundScope, http = replacement, files = files)
      val replay = store.open(source = url, cacheKey = "episode")

      assertThat(replay.read(position = 0, maxBytes = 8).toList()).isEqualTo(List<Byte>(8) { 1 })
      assertFailure { replay.read(position = chunkSize.toLong(), maxBytes = 1) }
        .isInstanceOf<EpisodeRepresentationChangedException>()
      assertFailure { replay.read(position = 0, maxBytes = 1) }
        .isInstanceOf<EpisodeRepresentationChangedException>()
      assertFailure { replay.info() }.isInstanceOf<EpisodeRepresentationChangedException>()
      assertThat(files.fileContent("episode/0")).isNull()
      replay.close()

      val restarted = store.open(source = url, cacheKey = "episode")
      assertThat(restarted.read(position = 0, maxBytes = 8).toList()).isEqualTo(List<Byte>(8) { 2 })
      assertThat(replacement.positions).isEqualTo(listOf(chunkSize.toLong(), null))
      restarted.close()
    }
  }

  @Test
  fun `replays a cached prefix without an ETag while the publisher is still connecting`() =
    runTest {
      val prefixSize = chunkSize * 2
      val data = ByteArray(prefixSize + 16) { offset -> (offset % 251).toByte() }
      val files = FakeStorage()
      val initial = TestHttp(data = data, etag = null)
      savePrefix(scope = backgroundScope, http = initial, files = files, size = prefixSize)

      val headers = CompletableDeferred<Unit>()
      val publisher = TestHttp(data = data, etag = null, beforeResponse = { headers.await() })
      val resumed =
        store(scope = backgroundScope, http = publisher, files = files)
          .open(source = url, cacheKey = "episode")
      val opening = async { resumed.info() to resumed.readExactly(position = 0, size = prefixSize) }
      runCurrent()
      assertThat(opening.isCompleted).isTrue()
      assertThat(publisher.positions).isEqualTo(listOf(null))
      val (info, prefix) = opening.await()
      assertThat(info.length).isEqualTo(data.size.toLong())
      assertThat(prefix.contentEquals(data.copyOf(prefixSize))).isTrue()

      val continuation = async { resumed.readExactly(position = prefixSize.toLong(), size = 16) }
      runCurrent()
      assertThat(continuation.isCompleted).isFalse()
      headers.complete(Unit)
      assertThat(continuation.await().toList()).isEqualTo(data.takeLast(16))
      assertThat(publisher.positions).isEqualTo(listOf(null))
      resumed.close()
    }

  @Test
  fun `opens only the saved prefix of an incomplete episode without contacting the publisher`() =
    runTest {
      val data = ByteArray(chunkSize + 16) { offset -> (offset % 251).toByte() }
      val files = FakeStorage()
      val initial = TestHttp(data = data, etag = null)
      savePrefix(scope = backgroundScope, http = initial, files = files)

      val publisher = TestHttp(data = data, beforeResponse = { error("The publisher is offline.") })
      val reopened =
        store(scope = backgroundScope, http = publisher, files = files)
          .open(source = url, cacheKey = "episode")
      val prefix = checkNotNull(reopened.cachedPrefix())

      assertThat(prefix.info().length).isEqualTo(chunkSize.toLong())
      assertThat(prefix.read(position = chunkSize - 2L, maxBytes = 16).toList())
        .isEqualTo(data.copyOfRange(fromIndex = chunkSize - 2, toIndex = chunkSize).toList())
      assertThat(prefix.read(position = chunkSize.toLong(), maxBytes = 16).isEmpty()).isTrue()
      runCurrent()
      assertThat(publisher.positions.isEmpty()).isTrue()
      prefix.close()
      reopened.close()
    }

  @Test
  fun `replays a saved prefix with unknown length before the publisher responds`() = runTest {
    val data = ByteArray(chunkSize + 16) { offset -> (offset % 251).toByte() }
    val cases = listOf(null to false, null to true, "\"original\"" to true)
    for ((etag, reportLength) in cases) {
      val files = FakeStorage()
      val initial = TestHttp(data = data, etag = etag, reportLength = false)
      savePrefix(scope = backgroundScope, http = initial, files = files)

      val headers = CompletableDeferred<Unit>()
      val publisher =
        TestHttp(
          data = data,
          etag = etag,
          reportLength = reportLength,
          beforeResponse = { headers.await() },
        )
      val reopened = store(scope = backgroundScope, http = publisher, files = files)
      val resumed = reopened.open(source = url, cacheKey = "episode")
      val opening = async { resumed.info() to resumed.read(position = 0, maxBytes = 16) }
      runCurrent()
      assertThat(opening.isCompleted).isTrue()
      val (info, prefix) = opening.await()
      assertThat(info.length).isNull()
      assertThat(prefix.toList()).isEqualTo(data.take(16))

      val continuation = async { resumed.readExactly(position = chunkSize.toLong(), size = 16) }
      runCurrent()
      assertThat(continuation.isCompleted).isFalse()
      headers.complete(Unit)
      assertThat(continuation.await().toList()).isEqualTo(data.takeLast(16))
      assertThat(resumed.read(position = data.size.toLong(), maxBytes = 1).isEmpty()).isTrue()
      resumed.close()

      val replay = reopened.open(source = url, cacheKey = "episode")
      assertThat(replay.info().length).isEqualTo(data.size.toLong())
      assertThat(publisher.positions).isEqualTo(listOf(chunkSize.toLong().takeIf { etag != null }))
      replay.close()
    }
  }

  @Test
  fun `stores the length when a verified prefix contains the entire response`() = runTest {
    val data = ByteArray(chunkSize) { offset -> (offset % 251).toByte() }
    val files = FakeStorage()
    val initial = TestHttp(data = data, etag = null, reportLength = false)
    savePrefix(scope = backgroundScope, http = initial, files = files)

    val publisher = TestHttp(data = data, etag = null)
    val reopened = store(scope = backgroundScope, http = publisher, files = files)
    val resumed = reopened.open(source = url, cacheKey = "episode")
    assertThat(resumed.read(position = data.size.toLong(), maxBytes = 1).isEmpty()).isTrue()
    resumed.close()

    val replay = reopened.open(source = url, cacheKey = "episode")
    assertThat(replay.info().length).isEqualTo(data.size.toLong())
    assertThat(publisher.positions).isEqualTo(listOf(null))
    replay.close()
  }

  @Test
  fun `invalidates a cached prefix when its last byte differs from the publisher`() = runTest {
    val prefixSize = chunkSize * 2
    val data = ByteArray(prefixSize + 16) { offset -> (offset % 251).toByte() }
    val files = FakeStorage()
    val initial = TestHttp(data = data, etag = "W/\"original\"")
    savePrefix(scope = backgroundScope, http = initial, files = files, size = prefixSize)

    val changed = data.copyOf().apply { this[prefixSize - 1] = -1 }
    val headers = CompletableDeferred<Unit>()
    val publisher = TestHttp(data = changed, etag = null, beforeResponse = { headers.await() })
    val store = store(scope = backgroundScope, http = publisher, files = files)
    val resumed = store.open(source = url, cacheKey = "episode")
    assertThat(resumed.read(position = prefixSize - 1L, maxBytes = 1).single())
      .isEqualTo(data[prefixSize - 1])
    headers.complete(Unit)
    assertFailure { resumed.read(position = prefixSize.toLong(), maxBytes = 1) }
      .isInstanceOf<EpisodeRepresentationChangedException>()
    assertFailure { resumed.read(position = 0, maxBytes = 1) }
      .isInstanceOf<EpisodeRepresentationChangedException>()
    assertThat(files.fileContent("episode/0")).isNull()
    assertThat(files.fileContent("episode/1")).isNull()
    resumed.close()

    val restarted = store.open(source = url, cacheKey = "episode")
    assertThat(
        restarted
          .readExactly(position = 0, size = prefixSize)
          .contentEquals(changed.copyOf(prefixSize)),
      )
      .isTrue()
    assertThat(publisher.positions).isEqualTo(listOf(null, null))
    restarted.close()
  }

  @Test
  fun `rechecks staged audio when an unversioned publisher transfer is replaced`() = runTest {
    val stagedBytes = 64 * 1024
    val gap = chunkSize + stagedBytes
    val data = ByteArray(gap + 16) { offset -> (offset % 251).toByte() }
    val files = FakeStorage()
    val initial = TestHttp(data = data, etag = null)
    savePrefix(scope = backgroundScope, http = initial, files = files)

    val publisherBytes = data.copyOf()
    val stalled = CompletableDeferred<Unit>()
    val publisher =
      TestHttp(data = publisherBytes, etag = null, readSize = stagedBytes) { _, offset ->
        if (offset == gap && stalled.complete(Unit)) {
          awaitCancellation()
        }
      }
    val resumed =
      store(scope = backgroundScope, http = publisher, files = files)
        .open(source = url, cacheKey = "episode")
    assertThat(resumed.read(position = 0, maxBytes = 1).single()).isEqualTo(data.first())
    assertThat(
        resumed
          .readExactly(position = chunkSize.toLong(), size = stagedBytes)
          .contentEquals(data.copyOfRange(fromIndex = chunkSize, toIndex = gap)),
      )
      .isTrue()
    assertThat(files.fileContent("episode/1")).isNull()
    val blocked = async { resumed.read(position = gap.toLong(), maxBytes = 1) }
    runCurrent()
    assertThat(stalled.isCompleted).isTrue()
    assertThat(blocked.isCompleted).isFalse()
    blocked.cancelAndJoin()

    publisherBytes[gap - 1] = -1
    assertFailure { resumed.read(position = gap.toLong(), maxBytes = 1) }
      .isInstanceOf<EpisodeRepresentationChangedException>()
    assertThat(publisher.positions).isEqualTo(listOf(null, null))
    assertThat(files.fileContent("episode/0")).isNull()
    resumed.close()
  }

  @Test
  fun `continues a partial copy when the publisher ignores ranges for the same version`() =
    runTest {
      val data = ByteArray(chunkSize + 16) { offset -> (offset % 251).toByte() }
      val files = FakeStorage()
      val http = TestHttp(data = data, ranges = false)
      savePrefix(scope = backgroundScope, http = http, files = files)

      val replay =
        store(scope = backgroundScope, http = http, files = files)
          .open(source = url, cacheKey = "episode")
      assertThat(replay.read(position = 0, maxBytes = 16).toList()).isEqualTo(data.take(16))
      assertThat(replay.readExactly(position = chunkSize.toLong(), size = 16).toList())
        .isEqualTo(data.takeLast(16))
      assertThat(http.positions).isEqualTo(listOf(null, chunkSize.toLong()))
      replay.close()
    }

  @Test
  fun `reads an uncached offset when the publisher ignores ranges`() = runTest {
    val data = ByteArray(chunkSize + 16) { offset -> (offset % 251).toByte() }
    val http = TestHttp(data, ranges = false)
    val reader =
      store(scope = backgroundScope, http = http, files = FakeStorage())
        .open(source = url, cacheKey = "episode")

    reader.info()
    assertThat(
        reader
          .readExactly(position = chunkSize.toLong(), size = 16)
          .contentEquals(data.takeLast(16).toByteArray()),
      )
      .isTrue()
    assertThat(http.positions).isEqualTo(listOf(null, chunkSize.toLong()))
    reader.close()
  }

  @Test
  fun `a forward seek streams the tail before filling the skipped chunks`() = runTest {
    val data = episodeData()
    val files = FakeStorage()
    val initial = Request(start = null, endInclusive = null)
    val target = chunkSize * 3L
    val tail = Request(start = target, endInclusive = null)
    val skipped = Request(start = chunkSize.toLong(), endInclusive = target - 1)
    val partialChunkSize = 64 * 1024
    val readingSkippedChunk = CompletableDeferred<Unit>()
    val initialCanceled = CompletableDeferred<Unit>()
    val http =
      TestHttp(
        data = data,
        readSize = partialChunkSize,
        onCanceled = { request ->
          if (request == initial) {
            initialCanceled.complete(Unit)
          }
        },
      ) { request, offset ->
        if (request == initial && offset == chunkSize + partialChunkSize) {
          readingSkippedChunk.complete(Unit)
          awaitCancellation()
        }
      }
    val reader =
      store(
          scope = backgroundScope,
          http = http,
          files = files,
          byteLimit = data.size.toLong(),
        )
        .open(source = url, cacheKey = "episode")

    assertThat(
        reader.readExactly(position = 0, size = chunkSize).contentEquals(data.copyOf(chunkSize)),
      )
      .isTrue()
    reader.readExactly(position = chunkSize.toLong(), size = partialChunkSize)
    runCurrent()
    assertThat(readingSkippedChunk.isCompleted).isTrue()
    assertThat(
        reader
          .readExactly(position = target, size = chunkSize)
          .contentEquals(data.copyOfRange(fromIndex = target.toInt(), toIndex = chunkSize * 4)),
      )
      .isTrue()
    runCurrent()
    assertThat(initialCanceled.isCompleted).isTrue()
    assertThat(http.requests).isEqualTo(listOf(initial, tail))

    assertThat(
        reader
          .readExactly(position = chunkSize * 4L, size = chunkSize)
          .contentEquals(data.copyOfRange(fromIndex = chunkSize * 4, toIndex = data.size)),
      )
      .isTrue()
    runCurrent()
    assertThat(http.requests).isEqualTo(listOf(initial, tail, skipped))
    reader.close()

    val replay =
      store(scope = backgroundScope, http = http, files = files, byteLimit = data.size.toLong())
        .open(source = url, cacheKey = "episode")
    assertThat(replay.readExactly(position = 0, size = data.size).contentEquals(data)).isTrue()
    assertThat(http.requests).isEqualTo(listOf(initial, tail, skipped))
    replay.close()
  }

  @Test
  fun `uncached playback reads preempt gap filling while cached reads keep it running`() = runTest {
    val data = episodeData()
    val target = chunkSize * 3L
    val missing = chunkSize * 2L
    val gap = Request(start = chunkSize.toLong(), endInclusive = target - 1)
    val files = FakeStorage()
    val filling = CompletableDeferred<Unit>()
    val fillCanceled = CompletableDeferred<Unit>()
    val http =
      TestHttp(
        data = data,
        onCanceled = { request ->
          if (request == gap) {
            fillCanceled.complete(Unit)
          }
        },
      ) { request, offset ->
        if (request == gap && offset.toLong() == missing && filling.complete(Unit)) {
          awaitCancellation()
        }
      }
    val reader =
      store(
          scope = backgroundScope,
          http = http,
          files = files,
          byteLimit = data.size.toLong(),
        )
        .open(source = url, cacheKey = "episode")
    reader.readExactly(position = 0, size = chunkSize)
    reader.readExactly(position = target, size = chunkSize * 2)
    runCurrent()
    assertThat(filling.isCompleted).isTrue()
    assertThat(files.fileContent("episode/1")?.size).isEqualTo(chunkSize)

    assertThat(reader.read(position = target, maxBytes = 1).single())
      .isEqualTo(data[target.toInt()])
    runCurrent()
    assertThat(fillCanceled.isCompleted).isFalse()
    assertThat(http.requests.last()).isEqualTo(gap)

    val foreground = async { reader.read(position = missing, maxBytes = 1) }
    runCurrent()
    assertThat(fillCanceled.isCompleted).isTrue()
    assertThat(foreground.isCompleted).isTrue()
    assertThat(foreground.await().single()).isEqualTo(data[missing.toInt()])
    assertThat(http.positions).isEqualTo(listOf(null, target, chunkSize.toLong(), missing))
    reader.close()
  }

  @Test
  fun `a changed representation cannot fill gaps in the cached audio`() = runTest {
    val data = episodeData()
    val files = FakeStorage()
    val http = TestHttp(data = data, boundedEtag = "\"replacement\"")
    val reader =
      store(scope = backgroundScope, http = http, files = files, byteLimit = data.size.toLong())
        .open(source = url, cacheKey = "episode")
    val target = chunkSize * 3L

    reader.readExactly(position = 0, size = chunkSize)
    reader.readExactly(position = target, size = chunkSize * 2)
    runCurrent()

    assertThat(http.requests.last())
      .isEqualTo(Request(start = chunkSize.toLong(), endInclusive = target - 1))
    assertThat(files.fileContent("episode/1")).isNull()
    assertThat(files.fileContent("episode/2")).isNull()
    assertThat(
        files
          .fileContent("episode/3")
          ?.contentEquals(data.copyOfRange(fromIndex = target.toInt(), toIndex = chunkSize * 4)),
      )
      .isEqualTo(true)
    reader.close()
  }

  @Test
  fun `replays a legacy prefix cache from disk`() = runTest {
    val data = byteArrayOf(1, 2, 3, 4)
    val sourceHash = url.encodeUtf8().sha256().hex()
    val index =
      """{"episode":{"sourceHash":"$sourceHash","contentType":"audio/mpeg","length":4,"etag":null,"storedBytes":4,"complete":true}}"""
    val files =
      FakeStorage(
        initialFiles = mapOf("index.json" to index.encodeToByteArray(), "episode/0" to data),
      )
    val http = TestHttp(data = byteArrayOf(0))
    val reader =
      store(scope = backgroundScope, http = http, files = files)
        .open(source = url, cacheKey = "episode")

    assertThat(reader.readExactly(position = 0, size = data.size).contentEquals(data)).isTrue()
    assertThat(http.requests).isEqualTo(emptyList())
    reader.close()
  }

  @Test
  fun `a write already underway is removed when the episode changes`() = runTest {
    val files = FakeStorage()
    val store = store(scope = backgroundScope, http = TestHttp(byteArrayOf(1)), files = files)
    val episode = store.open(source = url, cacheKey = "episode")
    val writeBarrier = CompletableDeferred<Unit>()
    files.writeBarrier = writeBarrier
    val read = async { episode.read(position = 0, maxBytes = 1) }
    files.writeStarted.await()

    store.retainEpisode("next")
    writeBarrier.complete(Unit)
    assertThat(read.await().toList()).isEqualTo(listOf<Byte>(1))
    runCurrent()

    assertThat(files.fileContent("episode/0")).isNull()
    episode.close()
  }

  @Test
  fun `a reader from a previous selection cannot recreate the cache`() = runTest {
    val data = byteArrayOf(1, 2)
    val files = FakeStorage()
    val store = store(scope = backgroundScope, http = TestHttp(data, readSize = 1), files = files)
    val previous = store.open(source = url, cacheKey = "episode")
    assertThat(previous.read(position = 0, maxBytes = 1).toList()).isEqualTo(listOf<Byte>(1))

    store.retainEpisode("next")
    store.retainEpisode("episode")
    assertThat(previous.read(position = 1, maxBytes = 1).toList()).isEqualTo(listOf<Byte>(2))
    previous.close()
    assertThat(files.fileContent("episode/0")).isNull()

    val current = store.open(source = url, cacheKey = "episode")
    assertThat(current.readExactly(position = 0, size = data.size).toList())
      .isEqualTo(data.toList())
    assertThat(files.fileContent("episode/0")?.toList()).isEqualTo(data.toList())
    current.close()
  }

  private suspend fun savePrefix(
    scope: CoroutineScope,
    http: HttpClient,
    files: FakeStorage,
    size: Int = chunkSize,
  ) {
    val episode =
      store(scope = scope, http = http, files = files).open(source = url, cacheKey = "episode")
    episode.readExactly(position = 0, size = size)
    episode.close()
  }

  private fun store(
    scope: CoroutineScope,
    http: HttpClient,
    files: FakeStorage,
    byteLimit: Long = 4L * chunkSize,
    openAudio: suspend (EpisodeKey) -> DownloadedAudio? = { null },
  ): EpisodeByteStore =
    EpisodeByteStore(
        scope = scope,
        http = http,
        cache = EpisodeChunkCache(directory = files.files, byteLimit = byteLimit),
        openAudio = openAudio,
      )
      .also { it.retainEpisode("episode") }

  private suspend fun EpisodeBytes.readExactly(position: Long, size: Int): ByteArray {
    val result = ByteArray(size)
    var received = 0
    while (received < size) {
      val read = read(position = position + received, maxBytes = size - received)
      check(read.isNotEmpty())
      read.copyInto(result, destinationOffset = received)
      received += read.size
    }
    return result
  }

  private fun episodeData(): ByteArray = ByteArray(chunkSize * 5) { (it / chunkSize).toByte() }

  private data class Request(val start: Long?, val endInclusive: Long?)

  private class TestHttp(
    private val data: ByteArray,
    private val etag: String? = "\"original\"",
    private val reportLength: Boolean = true,
    private val ranges: Boolean = true,
    private val readSize: Int = 64 * 1024,
    private val boundedEtag: String? = etag,
    private val onCanceled: (Request) -> Unit = {},
    private val beforeResponse: suspend (Request) -> Unit = {},
    private val beforeRead: suspend (Request, Int) -> Unit = { _, _ -> },
  ) : HttpClient {
    val requests = mutableListOf<Request>()
    val positions: List<Long?>
      get() = requests.map { it.start }

    override suspend fun <T : Any> get(
      url: String,
      parameters: Map<String, String>,
      retryUncompressed: Boolean,
      decode: (String) -> T,
    ): HttpResponse<T> = error("Unexpected text request in the episode store test.")

    override suspend fun getStream(
      url: String,
      start: Long?,
      endInclusive: Long?,
      ifRange: String?,
      onResponse: suspend (HttpClient.StreamResponse) -> Unit,
    ) {
      val request = Request(start = start, endInclusive = endInclusive)
      requests += request
      val range = start?.takeIf { ranges }
      val lastByte =
        if (range == null) data.lastIndex
        else minOf(endInclusive ?: data.lastIndex.toLong(), data.lastIndex.toLong()).toInt()
      val response =
        object : HttpClient.StreamResponse {
          override val status = if (range == null) 200 else 206
          private var position = range?.toInt() ?: 0

          override fun header(name: String): String? =
            when (name) {
              "Content-Length" -> (lastByte + 1 - (range ?: 0)).toString().takeIf { reportLength }
              "Content-Range" -> range?.let { "bytes $it-$lastByte/${data.size}" }
              "Content-Type" -> "audio/mpeg"
              "ETag" -> if (endInclusive == null) etag else boundedEtag
              else -> null
            }

          override suspend fun read(maxBytes: Int): ByteArray {
            beforeRead(request, position)
            val end = minOf(position + maxBytes, position + readSize, lastByte + 1)
            val read = data.copyOfRange(fromIndex = position, toIndex = end)
            position = end
            return read
          }
        }
      try {
        beforeResponse(request)
        onResponse(response)
      } catch (failure: CancellationException) {
        onCanceled(request)
        throw failure
      }
    }
  }
}
