package software.ralf.storymile.player

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import assertk.assertions.isTrue
import kotlin.test.Test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import software.ralf.storymile.http.HttpClient
import software.ralf.storymile.http.HttpResponse
import software.ralf.storymile.storage.testing.FakeStorage

class EpisodeByteStoreTest {
  private val chunkSize = EpisodeChunkCache.CHUNK_SIZE.toInt()
  private val url = "https://example.test/episode.mp3"

  @Test
  fun `serves bytes before the transfer finishes and replays from disk`() = runTest {
    val data = byteArrayOf(1, 2, 3, 4)
    val tail = CompletableDeferred<Unit>()
    val files = FakeStorage()
    val http =
      TestHttp(data, reportLength = false, readSize = 2) { offset ->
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
  fun `reuses a partial copy only after the server confirms the representation`() = runTest {
    val data = ByteArray(chunkSize + 16) { offset -> (offset % 251).toByte() }
    val files = FakeStorage()
    val http = TestHttp(data)
    val first =
      store(scope = backgroundScope, http = http, files = files)
        .open(source = url, cacheKey = "episode")
    assertThat(
        first.readExactly(position = 0, size = chunkSize).contentEquals(data.copyOf(chunkSize)),
      )
      .isTrue()
    first.close()

    val resumed =
      store(scope = backgroundScope, http = http, files = files)
        .open(source = url, cacheKey = "episode")
    assertThat(resumed.read(position = 0, maxBytes = 1).toList()).isEqualTo(listOf(data.first()))
    assertThat(
        resumed
          .readExactly(position = chunkSize.toLong(), size = 16)
          .contentEquals(data.takeLast(16).toByteArray()),
      )
      .isTrue()
    assertThat(http.positions).isEqualTo(listOf(null, chunkSize.toLong()))
    resumed.close()
  }

  @Test
  fun `restarts a partial copy when the publisher changes its bytes`() = runTest {
    val files = FakeStorage()
    val firstHttp = TestHttp(ByteArray(chunkSize + 8) { 1 })
    val first =
      store(scope = backgroundScope, http = firstHttp, files = files)
        .open(source = url, cacheKey = "episode")
    first.readExactly(position = 0, size = chunkSize)
    first.close()

    val replacement = TestHttp(ByteArray(chunkSize + 8) { 2 }, etag = "\"replacement\"")
    val replay =
      store(scope = backgroundScope, http = replacement, files = files)
        .open(source = url, cacheKey = "episode")
    assertThat(replay.read(position = 0, maxBytes = 8).toList()).isEqualTo(List<Byte>(8) { 2 })
    assertThat(replacement.positions).isEqualTo(listOf(chunkSize.toLong(), null))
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

  private fun store(
    scope: CoroutineScope,
    http: HttpClient,
    files: FakeStorage,
  ): EpisodeByteStore =
    EpisodeByteStore(
        scope = scope,
        http = http,
        cache = EpisodeChunkCache(directory = files.files, byteLimit = 4L * chunkSize),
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

  private class TestHttp(
    private val data: ByteArray,
    private val etag: String = "\"original\"",
    private val reportLength: Boolean = true,
    private val ranges: Boolean = true,
    private val readSize: Int = 8 * 1024,
    private val beforeRead: suspend (Int) -> Unit = {},
  ) : HttpClient {
    val positions = mutableListOf<Long?>()

    override suspend fun <T : Any> get(
      url: String,
      parameters: Map<String, String>,
      decode: (String) -> T,
    ): HttpResponse<T> = error("Unexpected text request in the episode store test.")

    override suspend fun getStream(
      url: String,
      start: Long?,
      onResponse: suspend (HttpClient.StreamResponse) -> Unit,
    ) {
      positions += start
      val range = start?.takeIf { ranges }
      val response =
        object : HttpClient.StreamResponse {
          override val status = if (range == null) 200 else 206
          private var position = range?.toInt() ?: 0

          override fun header(name: String): String? =
            when (name) {
              "Content-Length" -> data.size.toString().takeIf { reportLength }
              "Content-Range" -> range?.let { "bytes $it-${data.lastIndex}/${data.size}" }
              "Content-Type" -> "audio/mpeg"
              "ETag" -> etag
              else -> null
            }

          override suspend fun read(maxBytes: Int): ByteArray {
            beforeRead(position)
            val end = minOf(position + maxBytes, position + readSize, data.size)
            val read = data.copyOfRange(fromIndex = position, toIndex = end)
            position = end
            return read
          }
        }
      onResponse(response)
    }
  }
}
