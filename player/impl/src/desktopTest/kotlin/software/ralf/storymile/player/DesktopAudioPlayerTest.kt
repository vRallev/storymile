package software.ralf.storymile.player

import assertk.assertThat
import assertk.assertions.isBetween
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isLessThan
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.isTrue
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import software.ralf.storymile.downloads.DownloadedAudio
import software.ralf.storymile.http.HttpClient
import software.ralf.storymile.http.HttpResponse
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.storage.testing.FakeStorage

class DesktopAudioPlayerTest {
  @Test
  fun `preparing does not open the audio device and playing waits for preparation`() = runTest {
    val decoded = CompletableDeferred<PcmAudio>()
    val output = TestOutput()
    val player: AudioPlayer = DesktopAudioPlayer(backgroundScope, { decoded.await() }, { output })

    player.load("episode")
    runCurrent()
    assertThat(player.state.value.isReady).isFalse()
    assertThat(output.opened).isFalse()

    player.play()
    runCurrent()
    assertThat(player.state.value.isPlaying).isFalse()
    assertThat(player.state.value.playWhenReady).isTrue()
    decoded.complete(tone())
    runCurrent()
    assertThat(player.state.value.isPlaying).isTrue()
    assertThat(output.opened).isTrue()
    player.close()
  }

  @Test
  fun `plays a complete download to the end while the publisher is offline`() = runBlocking {
    val fixture =
      checkNotNull(javaClass.getResourceAsStream("/test-episode.mp3")).use { it.readBytes() }
    val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    val output = TestOutput(consumeImmediately = true)
    val store =
      EpisodeByteStore(
        scope = scope,
        http = ThrottledEpisode(fixture) { error("The publisher is offline.") },
        cache = EpisodeChunkCache(directory = FakeStorage().files, byteLimit = 0L),
        downloads = DownloadedAudio { TestDownloadedFile(fixture) },
      )
    store.retainEpisode(
      cacheKey = "episode",
      episode = EpisodeKey(feedUrl = "https://example.test/feed", sourceEpisodeId = "1"),
    )
    val player: AudioPlayer =
      DesktopAudioPlayer(
        coroutineScope = scope,
        decode = { error("Expected shared episode bytes.") },
        createOutput = { output },
        openEpisode = { url, key -> store.open(source = url, cacheKey = key) },
      )
    try {
      player.loadEpisode(source = "https://example.test/episode.mp3", cacheKey = "episode")
      player.play()
      val result =
        withTimeout(30.seconds) { player.state.first { it.hasEnded || it.error != null } }
      assertThat(result.error).isNull()
      assertThat(output.written.toByteArray().any { it != 0.toByte() }).isTrue()
    } finally {
      player.close()
      scope.cancel()
    }
  }

  @Test
  fun `plays downloaded audio while the remaining episode is still loading`() = runBlocking {
    val audioBytes =
      checkNotNull(javaClass.getResourceAsStream("/test-episode.mp3")).use { it.readBytes() }
    // ID3v2.4 stores tag size in seven-bit groups. Artwork bytes must not count as audio.
    val tag = byteArrayOf(73, 68, 51, 4, 0, 0, 0, 1, 0, 0).copyOf(10 + 16 * 1024)
    val fixture = tag + audioBytes
    val tailRequested = CompletableDeferred<Unit>()
    val tail = CompletableDeferred<Unit>()
    val closed = CompletableDeferred<Unit>()
    val firstPartSize = tag.size + 16 * 1024
    val waitForIo = 30.seconds
    val episode =
      object : EpisodeBytes {
        override suspend fun info() =
          EpisodeByteInfo(
            length = fixture.size.toLong(),
            contentType = "audio/mpeg",
            supportsRanges = false,
          )

        override suspend fun read(position: Long, maxBytes: Int): ByteArray {
          val boundary =
            if (position < firstPartSize) firstPartSize
            else {
              tailRequested.complete(Unit)
              tail.await()
              fixture.size
            }
          return fixture.copyOfRange(position.toInt(), minOf(position.toInt() + maxBytes, boundary))
        }

        override fun close() {
          closed.complete(Unit)
        }
      }
    val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    val output = TestOutput()
    val player: AudioPlayer =
      DesktopAudioPlayer(
        coroutineScope = scope,
        decode = { error("Expected shared episode bytes.") },
        createOutput = { output },
        openEpisode = { _, _ -> episode },
      )
    try {
      player.loadEpisode(source = "https://example.com/episode.mp3", cacheKey = "episode")
      player.play()
      withTimeout(waitForIo) {
        player.state.first { it.isPlaying }
        tailRequested.await()
      }
      assertThat(output.written.toByteArray().any { it != 0.toByte() }).isTrue()
      assertThat(player.state.value.hasEnded).isFalse()
      // This 128 kb/s stream has no index. Its duration is still an estimate.
      assertThat(player.state.value.estimatedDurationMillis).isEqualTo(audioBytes.size / 16L)
      assertThat(player.state.value.durationMillis).isEqualTo(0L)

      player.seekTo(positionMillis = 20_000, requestId = 1)
      val seeking = withTimeout(waitForIo) { player.state.first { it.appliedSeekRequestId == 1 } }
      assertThat(seeking.positionMillis).isEqualTo(20_000L)
      assertThat(seeking.durationMillis).isEqualTo(0L)
      assertThat(seeking.decodedThroughMillis).isNotNull().isBetween(1L, seeking.positionMillis - 1)

      player.clear()
      withTimeout(waitForIo) { closed.await() }
    } finally {
      player.close()
      scope.cancel()
    }
  }

  @Test
  fun `plays a partly cached episode without an ETag while the publisher connects`() = runBlocking {
    val fixture = indexedEpisode()
    val files = FakeStorage().files
    val source = "https://example.test/episode.mp3"
    val cacheKey = "episode"
    val prefixSize = EpisodeChunkCache.CHUNK_SIZE

    fun store(scope: CoroutineScope, http: HttpClient): EpisodeByteStore =
      EpisodeByteStore(
          scope = scope,
          http = http,
          downloads = DownloadedAudio { null },
          cache = EpisodeChunkCache(directory = files, byteLimit = fixture.size.toLong()),
        )
        .also { it.retainEpisode(cacheKey) }

    val seedScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    val original = ThrottledEpisode(data = fixture, prefixLimit = prefixSize, etag = null)
    val previous =
      store(scope = seedScope, http = original).open(source = source, cacheKey = cacheKey)
    try {
      withTimeout(30.seconds) {
        var position = 0L
        while (position < prefixSize) {
          val bytes = previous.read(position = position, maxBytes = (prefixSize - position).toInt())
          check(bytes.isNotEmpty())
          position += bytes.size
        }
      }
    } finally {
      previous.close()
      seedScope.cancel()
    }

    val contactingPublisher = CompletableDeferred<Unit>()
    val upstream =
      ThrottledEpisode(data = fixture, etag = null) {
        contactingPublisher.complete(Unit)
        awaitCancellation()
      }
    val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    val reopened = store(scope = scope, http = upstream)
    val output = TestOutput()
    val player: AudioPlayer =
      DesktopAudioPlayer(
        coroutineScope = scope,
        decode = { error("Expected shared episode bytes.") },
        createOutput = { output },
        openEpisode = { url, key -> reopened.open(source = url, cacheKey = key) },
      )
    try {
      player.loadEpisode(source = source, cacheKey = cacheKey)
      player.play()
      val started =
        withTimeout(30.seconds) {
          contactingPublisher.await()
          player.state.first { it.isPlaying || it.error != null }
        }
      assertThat(started.error).isNull()
      assertThat(output.written.toByteArray().any { it != 0.toByte() }).isTrue()
    } finally {
      player.close()
      scope.cancel()
    }
  }

  @Test
  fun `a reopened unindexed episode seeks to the cached tail without decoding the prefix`() =
    runBlocking {
      val clip =
        checkNotNull(javaClass.getResourceAsStream("/test-episode.mp3")).use { it.readBytes() }
      val fixture = clip + clip + clip
      val files = FakeStorage().files
      val source = "https://example.test/episode.mp3"
      val key = "episode"

      fun store(scope: CoroutineScope, http: HttpClient): EpisodeByteStore =
        EpisodeByteStore(
            scope = scope,
            http = http,
            downloads = DownloadedAudio { null },
            cache = EpisodeChunkCache(directory = files, byteLimit = fixture.size.toLong()),
          )
          .also { it.retainEpisode(key) }

      val firstScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
      val initial =
        store(
          scope = firstScope,
          http = ThrottledEpisode(data = fixture, prefixLimit = fixture.size.toLong(), etag = null),
        )
      val first: AudioPlayer =
        DesktopAudioPlayer(
          coroutineScope = firstScope,
          decode = { error("Expected shared episode bytes.") },
          createOutput = { TestOutput(consumeImmediately = true) },
          openEpisode = { url, cacheKey -> initial.open(source = url, cacheKey = cacheKey) },
        )
      val target =
        try {
          first.loadEpisode(source = source, cacheKey = key)
          first.play()
          val ended =
            withTimeout(30.seconds) { first.state.first { it.hasEnded || it.error != null } }
          assertThat(ended.error).isNull()
          ended.durationMillis - 1_000
        } finally {
          first.close()
          firstScope.cancel()
        }

      val replayScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
      val requests = AtomicInteger()
      val reopened =
        store(
          scope = replayScope,
          http =
            ThrottledEpisode(fixture) {
              requests.incrementAndGet()
              error("The publisher is offline.")
            },
        )
      val player: AudioPlayer =
        DesktopAudioPlayer(
          coroutineScope = replayScope,
          decode = { error("Expected shared episode bytes.") },
          createOutput = { TestOutput() },
          openEpisode = { url, cacheKey ->
            val bytes = reopened.open(source = url, cacheKey = cacheKey)
            object : EpisodeBytes by bytes {
              override suspend fun read(position: Long, maxBytes: Int): ByteArray {
                if (position in clip.size.toLong() until 2L * clip.size) {
                  // Only the cache scan can read this region during replay.
                  awaitCancellation()
                }
                return bytes.read(position = position, maxBytes = maxBytes)
              }
            }
          },
        )
      try {
        player.loadEpisode(source = source, cacheKey = key)
        player.play()
        withTimeout(30.seconds) { player.state.first { it.isPlaying } }
        player.seekTo(target)
        val resumed =
          withTimeout(30.seconds) {
            player.state.first { (it.isPlaying && it.positionMillis == target) || it.error != null }
          }
        assertThat(resumed.error).isNull()
        assertThat(requests.get()).isEqualTo(0)
      } finally {
        player.close()
        replayScope.cancel()
      }
    }

  @Test
  fun `an indexed seek plays over a new range while the initial transfer is blocked`() =
    runBlocking {
      val fixture = indexedEpisode()
      val upstream = ThrottledEpisode(fixture)
      val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
      val store =
        EpisodeByteStore(
          scope = scope,
          http = upstream,
          downloads = DownloadedAudio { null },
          cache =
            EpisodeChunkCache(directory = FakeStorage().files, byteLimit = fixture.size.toLong()),
        )
      store.retainEpisode("episode")
      val outputs = ConcurrentLinkedQueue<TestOutput>()
      val readers = AtomicInteger()
      val player: AudioPlayer =
        DesktopAudioPlayer(
          coroutineScope = scope,
          decode = { error("Expected shared episode bytes.") },
          createOutput = { TestOutput().also { outputs.add(it) } },
          openEpisode = { source, key ->
            readers.incrementAndGet()
            store.open(source = source, cacheKey = key)
          },
        )
      try {
        player.loadEpisode(source = "https://example.test/episode.mp3", cacheKey = "episode")
        player.play()
        withTimeout(30.seconds) {
          player.state.first { it.isPlaying }
          upstream.prefixBlocked.await()
        }

        val targetMillis = 48_000L
        player.seekTo(targetMillis)
        withTimeout(30.seconds) {
          assertThat(upstream.rangeStart.await()).isEqualTo(EpisodeChunkCache.CHUNK_SIZE)
          upstream.prefixCanceled.await()
          player.state.first { it.isPlaying && it.positionMillis == targetMillis }
        }

        assertThat(readers.get()).isEqualTo(1)
        assertThat(outputs.last().written.toByteArray().any { it != 0.toByte() }).isTrue()
      } finally {
        player.close()
        scope.cancel()
      }
    }

  @Test
  fun `progress follows heard frames and pause discards queued audio`() = runTest {
    val output = TestOutput()
    val player: AudioPlayer = DesktopAudioPlayer(backgroundScope, { tone() }, { output })
    player.load("episode")
    player.play()
    runCurrent()

    // Rendering ahead into the device buffer must not move the displayed position.
    assertThat(output.queuedFrames > 0).isTrue()
    assertThat(player.state.value.positionMillis).isEqualTo(0L)
    output.consume(2_400)
    advanceTimeBy(10)
    runCurrent()
    assertThat(player.state.value.positionMillis).isEqualTo(50L)

    player.pause()
    runCurrent()
    assertThat(player.state.value.isPlaying).isFalse()
    assertThat(player.state.value.playWhenReady).isFalse()
    assertThat(output.queuedFrames).isEqualTo(0)
    output.consume(2_400)
    advanceTimeBy(100)
    runCurrent()
    assertThat(player.state.value.positionMillis).isEqualTo(50L)
    player.close()
  }

  @Test
  fun `seeking and speed changes discard old audio and preserve the current position`() = runTest {
    val output = TestOutput()
    val player: AudioPlayer = DesktopAudioPlayer(backgroundScope, { tone() }, { output })
    player.load("episode")
    player.play()
    runCurrent()
    output.consume(2_400)

    player.setSpeed(2f)
    runCurrent()
    assertThat(player.state.value.positionMillis).isEqualTo(50L)
    output.consume(2_400)
    advanceTimeBy(10)
    runCurrent()
    assertThat(player.state.value.positionMillis).isEqualTo(150L)

    player.seekTo(1_000)
    runCurrent()
    assertThat(player.state.value.positionMillis).isEqualTo(1_000L)
    output.consume(2_400)
    advanceTimeBy(10)
    runCurrent()
    assertThat(player.state.value.positionMillis).isEqualTo(1_100L)
    player.close()
  }

  @Test
  fun `seeks return promptly while the audio device is blocked`() = runBlocking {
    val writing = CompletableDeferred<Unit>()
    val releaseWrite = CountDownLatch(1)
    val device = TestOutput()
    val blockedOutput =
      object : AudioOutput by device {
        override fun write(bytes: ByteArray, offset: Int, count: Int): Int {
          writing.complete(Unit)
          check(releaseWrite.await(30, TimeUnit.SECONDS))
          return device.write(bytes = bytes, offset = offset, count = count)
        }
      }
    val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    val player: AudioPlayer =
      DesktopAudioPlayer(
        coroutineScope = scope,
        decode = { tone() },
        createOutput = { blockedOutput },
      )
    try {
      player.load("episode")
      player.play()
      withTimeout(5.seconds) { writing.await() }

      val seeks = scope.async {
        player.seekTo(positionMillis = 500, requestId = 1)
        player.seekTo(positionMillis = 1_000, requestId = 2)
      }
      withTimeout(5.seconds) { seeks.await() }
      assertThat(player.state.value.appliedSeekRequestId).isEqualTo(0)

      releaseWrite.countDown()
      val state = withTimeout(5.seconds) { player.state.first { it.appliedSeekRequestId == 2 } }
      assertThat(state.positionMillis).isEqualTo(1_000L)
    } finally {
      releaseWrite.countDown()
      player.close()
      scope.cancel()
    }
  }

  @Test
  fun `seeking to the last millisecond writes only the remaining samples`() = runTest {
    val audio = tone(seconds = 2)
    val output = TestOutput()
    val player: AudioPlayer = DesktopAudioPlayer(backgroundScope, { audio }, { output })
    player.load("episode")
    player.play()
    runCurrent()
    output.written.reset()

    player.seekTo(1_999)
    runCurrent()

    val lastMillisecond = ByteBuffer.allocate(48 * Short.SIZE_BYTES)
    audio.readFrames(startFrame = audio.frameCount - 48, destination = lastMillisecond)
    assertThat(output.written.toByteArray().toList()).isEqualTo(lastMillisecond.array().toList())
    player.close()
  }

  @Test
  fun `replacement prepares paused keeps speed and ignores a late decoder`() = runTest {
    val oldAudio = CompletableDeferred<PcmAudio>()
    val outputs = mutableListOf<TestOutput>()
    val player: AudioPlayer =
      DesktopAudioPlayer(
        backgroundScope,
        { source ->
          if (source == "old") {
            withContext(NonCancellable) { oldAudio.await() }
          } else {
            tone()
          }
        },
        { TestOutput().also { outputs += it } },
      )
    player.load("old")
    player.play()
    runCurrent()
    player.setSpeed(2f)
    player.load("new")
    runCurrent()
    assertThat(player.state.value.source).isEqualTo("new")
    assertThat(player.state.value.isReady).isTrue()
    assertThat(player.state.value.isPlaying).isFalse()
    assertThat(outputs.isEmpty()).isTrue()
    val oldTone = tone(seconds = 1)
    oldAudio.complete(oldTone)
    runCurrent()
    assertThat(oldTone.closed).isTrue()
    assertThat(player.state.value.durationMillis).isEqualTo(2_000L)

    player.play()
    runCurrent()
    outputs.single().consume(2_400)
    advanceTimeBy(10)
    runCurrent()
    assertThat(player.state.value.positionMillis).isEqualTo(100L)
    player.close()
    runCurrent()
    assertThat(outputs.single().closed).isTrue()
    assertThat(player.state.value.isPlaying).isFalse()
    player.play()
    player.load("after close")
    runCurrent()
    assertThat(player.state.value.source).isEqualTo("new")
    assertThat(player.state.value.isPlaying).isFalse()
  }

  @Test
  fun `output failures become player errors and release the audio device`() = runTest {
    val output = TestOutput(failOpening = true)
    val player: AudioPlayer = DesktopAudioPlayer(backgroundScope, { tone() }, { output })
    player.load("episode")
    player.play()
    runCurrent()
    assertThat(player.state.value.error).isNotNull()
    assertThat(player.state.value.isPlaying).isFalse()
    assertThat(output.closed).isTrue()
    player.close()
  }

  @Test
  fun `clearing releases playback and leaves the player available for the next episode`() =
    runTest {
      val outputs = mutableListOf<TestOutput>()
      val tones = mutableListOf<TestTone>()
      val player: AudioPlayer =
        DesktopAudioPlayer(
          coroutineScope = backgroundScope,
          decode = { tone().also { tones += it } },
          createOutput = { TestOutput().also { outputs += it } },
        )
      player.load("episode")
      player.play()
      runCurrent()

      player.clear()
      runCurrent()

      assertThat(player.state.value).isEqualTo(AudioPlayer.State())
      assertThat(outputs.single().closed).isTrue()
      assertThat(tones.single().closed).isTrue()

      player.load("next episode")
      player.play()
      runCurrent()

      assertThat(player.state.value.source).isEqualTo("next episode")
      assertThat(player.state.value.isPlaying).isTrue()
      player.close()
      runCurrent()
      assertThat(tones.last().closed).isTrue()
    }

  @Test
  fun `speed changes duration while preserving pitch and end waits for the device`() = runTest {
    for (speed in listOf(0.5f, 1f, 1.2f, 1.5f, 2f)) {
      val output = TestOutput()
      val player: AudioPlayer = DesktopAudioPlayer(backgroundScope, { tone() }, { output })
      player.setSpeed(speed)
      player.load("episode")
      player.play()
      runCurrent()
      repeat(450) {
        output.consume(480)
        advanceTimeBy(10)
        runCurrent()
      }
      assertThat(player.state.value.hasEnded).isTrue()
      assertThat(player.state.value.isPlaying).isFalse()
      assertThat(player.state.value.playWhenReady).isFalse()
      assertThat(player.state.value.positionMillis).isEqualTo(2_000L)

      val bytes = output.written.toByteArray()
      val samples =
        ShortArray(bytes.size / 2) { index ->
          ((bytes[index * 2].toInt() and 0xff) or (bytes[index * 2 + 1].toInt() shl 8)).toShort()
        }
      assertThat(abs(samples.size - 96_000 / speed)).isLessThan(1_920f)
      // Measure the steady part, excluding the time-stretcher's leading and trailing edges.
      val start = 4_800
      val end = samples.size - 4_800
      val crossings = (start + 1 until end).count { samples[it - 1] <= 0 && samples[it] > 0 }
      val frequency = crossings * 48_000f / (end - start)
      assertThat(abs(frequency - 440)).isLessThan(3f)
      player.close()
    }
  }

  private fun indexedEpisode(): ByteArray {
    val fixture =
      checkNotNull(javaClass.getResourceAsStream("/test-episode.mp3")).use { it.readBytes() }
    // The fixture consists of 384-byte MPEG-2 mono frames. Add an Info frame for four repeats.
    val frameSize = 384
    val repeats = 4
    val bytes = ByteArray(frameSize + fixture.size * repeats)
    fixture.copyInto(destination = bytes, endIndex = 4)
    ByteBuffer.wrap(bytes)
      .position(13)
      .put("Info".encodeToByteArray())
      .putInt(3)
      .putInt(fixture.size / frameSize * repeats)
      .putInt(bytes.size)
    repeat(repeats) { index ->
      fixture.copyInto(destination = bytes, destinationOffset = frameSize + index * fixture.size)
    }
    return bytes
  }

  private class ThrottledEpisode(
    private val data: ByteArray,
    private val prefixLimit: Long = 16 * 1024L,
    private val etag: String? = "\"original\"",
    private val beforeResponse: suspend () -> Unit = {},
  ) : HttpClient {
    val prefixBlocked = CompletableDeferred<Unit>()
    val prefixCanceled = CompletableDeferred<Unit>()
    val rangeStart = CompletableDeferred<Long>()

    override suspend fun <T : Any> get(
      url: String,
      parameters: Map<String, String>,
      retryUncompressed: Boolean,
      decode: (String) -> T,
    ): HttpResponse<T> = error("Expected an audio request.")

    override suspend fun getStream(
      url: String,
      start: Long?,
      endInclusive: Long?,
      onResponse: suspend (HttpClient.StreamResponse) -> Unit,
    ) {
      beforeResponse()
      if (start != null) {
        rangeStart.complete(start)
      }
      val end = endInclusive?.plus(1) ?: data.size.toLong()
      onResponse(
        object : HttpClient.StreamResponse {
          override val status = if (start == null) 200 else 206
          private var position = start ?: 0L

          override fun header(name: String): String? =
            when (name) {
              "Accept-Ranges" -> "bytes"
              "Content-Length" -> (end - (start ?: 0)).toString()
              "Content-Range" -> start?.let { "bytes $it-${end - 1}/${data.size}" }
              "Content-Type" -> "audio/mpeg"
              "ETag" -> etag
              else -> null
            }

          override suspend fun read(maxBytes: Int): ByteArray {
            val limit = if (start == null) minOf(prefixLimit, end) else end
            if (limit < end && position == limit) {
              prefixBlocked.complete(Unit)
              try {
                awaitCancellation()
              } finally {
                prefixCanceled.complete(Unit)
              }
            }
            val next = minOf(position + maxBytes, limit)
            val bytes = data.copyOfRange(fromIndex = position.toInt(), toIndex = next.toInt())
            position = next
            return bytes
          }
        },
      )
    }
  }

  private fun tone(seconds: Int = 2): TestTone = TestTone(seconds)

  private class TestTone(seconds: Int) :
    PcmAudio(sampleRate = 48_000, channels = 1, frameCount = 48_000 * seconds) {
    var closed = false
      private set

    override fun readFrames(startFrame: Int, destination: ByteBuffer) {
      destination.order(ByteOrder.LITTLE_ENDIAN)
      repeat(destination.remaining() / Short.SIZE_BYTES) { index ->
        val sample = sin(2 * PI * 440 * (startFrame + index) / sampleRate) * 16_000
        destination.putShort(sample.toInt().toShort())
      }
    }

    override fun close() {
      closed = true
    }
  }

  private class TestOutput(
    private val failOpening: Boolean = false,
    private val consumeImmediately: Boolean = false,
  ) : AudioOutput {
    override var playedFrames = 0L
      private set

    override val availableBytes: Int
      get() = (4_800 - queuedFrames) * frameBytes

    var queuedFrames = 0
      private set

    var opened = false
      private set

    var closed = false
      private set

    val written = ByteArrayOutputStream()
    private var playing = false
    private var frameBytes = 2

    override fun open(audio: PcmAudio) {
      check(!failOpening) { "No audio output device." }
      frameBytes = audio.channels * 2
      opened = true
    }

    override fun start() {
      playing = true
    }

    override fun stop() {
      playing = false
    }

    override fun flush() {
      queuedFrames = 0
    }

    override fun write(bytes: ByteArray, offset: Int, count: Int): Int {
      written.write(bytes, offset, count)
      if (consumeImmediately) {
        playedFrames += count / frameBytes
      } else {
        queuedFrames += count / frameBytes
      }
      return count
    }

    override fun close() {
      closed = true
      playing = false
      queuedFrames = 0
    }

    fun consume(frames: Int) {
      if (playing) {
        val consumed = frames.coerceAtMost(queuedFrames)
        queuedFrames -= consumed
        playedFrames += consumed
      }
    }
  }
}
