package software.ralf.storymile.player

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isTrue
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers

class WasmJsAudioPlayerTest {
  private val browser = installTestBrowserAudio()
  private var opened = 0
  private var closed = 0
  private var media: ByteArray? = null
  private val player: AudioPlayer =
    WasmJsAudioPlayer(
      coroutineScope = CoroutineScope(Dispatchers.Unconfined),
      openEpisode = { _, _ ->
        opened++
        object : EpisodeBytes {
          override suspend fun info() =
            EpisodeByteInfo(
              length = checkNotNull(media).size.toLong(),
              contentType = "audio/mpeg",
              supportsRanges = true,
            )

          override suspend fun read(position: Long, maxBytes: Int): ByteArray {
            val bytes = checkNotNull(media)
            return bytes.copyOfRange(
              fromIndex = position.toInt(),
              toIndex = minOf(position.toInt() + maxBytes, bytes.size),
            )
          }

          override fun close() {
            closed++
          }
        }
      },
    )

  @AfterTest
  fun tearDown() {
    player.close()
    browser.restore()
  }

  @Test
  fun preparesTheEmptyElementDuringTheGestureWithoutReloadingAnActiveEpisode() {
    player.prepareForPlayback()
    assertThat(browser.loadCount).isEqualTo(1)

    player.load("episode.mp3")
    player.play()
    browser.prepare(30.0)
    browser.startPlaying()
    browser.advance(8.0)
    player.prepareForPlayback()

    assertThat(browser.elementCount).isEqualTo(1)
    assertThat(browser.loadCount).isEqualTo(2)
    assertThat(player.state.value.positionMillis).isEqualTo(8_000)
    assertThat(player.state.value.isPlaying).isTrue()
  }

  @Test
  fun reportsTheMediaClockAndActualPlayback() {
    player.load("episode-1.mp3")
    player.play()

    assertThat(browser.playCount).isEqualTo(1)
    assertThat(player.state.value.isPlaying).isFalse()
    assertThat(player.state.value.isReady).isFalse()

    browser.prepare(123.5)
    browser.startPlaying()
    browser.advance(20.25)

    assertThat(player.state.value.durationMillis).isEqualTo(123_500)
    assertThat(player.state.value.positionMillis).isEqualTo(20_250)
    assertThat(player.state.value.isPlaying).isTrue()
    assertThat(player.state.value.playWhenReady).isTrue()
    assertThat(player.state.value.isReady).isTrue()

    player.pause()

    assertThat(player.state.value.isPlaying).isFalse()
    assertThat(player.state.value.playWhenReady).isFalse()
    assertThat(player.state.value.positionMillis).isEqualTo(20_250)
  }

  @Test
  fun keepsPlaybackRequestedWhileBufferingButClearsItForNativePause() {
    player.load("episode-1.mp3")
    browser.prepare(30.0)
    player.play()
    browser.startPlaying()
    browser.waitForData()

    assertThat(player.state.value.isPlaying).isFalse()
    assertThat(player.state.value.playWhenReady).isTrue()

    browser.nativePause()

    assertThat(player.state.value.isPlaying).isFalse()
    assertThat(player.state.value.playWhenReady).isFalse()
  }

  @Test
  fun appliesOnlyTheLatestSeekBeforeMetadataAndClampsToTheDuration() {
    player.load("episode-1.mp3")
    player.seekTo(positionMillis = 20_000, requestId = 1)
    player.seekTo(positionMillis = 50_000, requestId = 2)
    assertThat(player.state.value.appliedSeekRequestId).isEqualTo(0)

    browser.prepare(30.0)

    assertThat(player.state.value.positionMillis).isEqualTo(30_000)
    assertThat(player.state.value.appliedSeekRequestId).isEqualTo(2)

    player.seekTo(positionMillis = -5_000, requestId = 3)

    assertThat(player.state.value.positionMillis).isEqualTo(0)
    assertThat(player.state.value.appliedSeekRequestId).isEqualTo(3)

    player.load("episode-2.mp3")

    assertThat(player.state.value.appliedSeekRequestId).isEqualTo(0)
  }

  @Test
  fun acceptsAnotherSeekWhileBuffering() {
    player.load("episode-1.mp3")
    browser.prepare(45.0)
    player.play()
    browser.startPlaying()
    player.seekTo(positionMillis = 30_000, requestId = 1)
    browser.waitForData()

    player.seekTo(positionMillis = 10_000, requestId = 2)

    assertThat(player.state.value.positionMillis).isEqualTo(10_000)
    assertThat(player.state.value.appliedSeekRequestId).isEqualTo(2)
    assertThat(player.state.value.playWhenReady).isTrue()
    assertThat(player.state.value.isPlaying).isFalse()
  }

  @Test
  fun ignoresRejectedPlayRequestsAfterSourceChangesAndPause() {
    player.load("episode-1.mp3")
    player.play()
    player.load("episode-2.mp3")
    browser.prepare(40.0)
    player.play()
    browser.startPlaying()
    browser.rejectPlay(0, "Previous episode was replaced")

    assertThat(player.state.value.source).isEqualTo("episode-2.mp3")
    assertThat(player.state.value.isPlaying).isTrue()
    assertThat(player.state.value.error).isNull()

    player.pause()
    browser.rejectPlay(1, "Playback was paused")

    assertThat(player.state.value.error).isNull()

    player.play()
    browser.rejectPlay(2, "Playback is not allowed")

    assertThat(player.state.value.error).isEqualTo("Playback is not allowed")
    assertThat(player.state.value.isPlaying).isFalse()
    assertThat(player.state.value.playWhenReady).isFalse()
  }

  @Test
  fun fallsBackToPublisherWithoutLosingPositionOrPlaybackIntent() {
    browser.enableManagedPlayback()
    val source = "https://publisher.example/episode.mp3"
    player.loadEpisode(source = source, cacheKey = "episode")
    player.play()
    browser.prepare(30.0)
    browser.startPlaying()
    browser.advance(8.0)

    browser.failMedia()

    assertThat(browser.source).isEqualTo(source)
    assertThat(browser.playCount).isEqualTo(2)
    assertThat(browser.elementCount).isEqualTo(1)
    assertThat(player.state.value.source).isEqualTo(source)
    assertThat(player.state.value.playWhenReady).isTrue()
    assertThat(player.state.value.error).isNull()
    assertThat(opened).isEqualTo(1)
    assertThat(closed).isEqualTo(1)

    browser.prepare(30.0)
    assertThat(player.state.value.positionMillis).isEqualTo(8_000)
  }

  @Test
  fun estimatesFromManagedReadsBeforeMetadataAndClearsTheEstimateOnPublisherFallback() {
    media = mp3TestFrames(1_000)
    browser.enableManagedPlayback()
    player.loadEpisode(source = "https://publisher.example/episode.mp3", cacheKey = "episode")

    browser.readManagedPrefix(384 * 8)

    assertThat(player.state.value.durationMillis).isEqualTo(0L)
    assertThat(player.state.value.estimatedDurationMillis).isEqualTo(24_000L)
    browser.prepare(25.0)
    assertThat(player.state.value.durationMillis).isEqualTo(25_000L)

    browser.failMedia()

    assertThat(player.state.value.estimatedDurationMillis).isNull()
    assertThat(closed).isEqualTo(1)
  }

  @Test
  fun playsPublisherUrlWhenNoServiceWorkerControlsThePage() {
    val source = "https://publisher.example/episode.mp3"
    player.loadEpisode(source = source, cacheKey = "episode")

    assertThat(browser.source).isEqualTo(source)
    assertThat(opened).isEqualTo(0)
  }

  @Test
  fun preservesPitchAndSpeedAcrossEpisodes() {
    assertThat(browser.speed).isEqualTo(1.0)
    assertThat(browser.preservesPitch).isTrue()

    player.load("episode-1.mp3")
    player.setSpeed(1.5f)
    player.load("episode-2.mp3")

    assertThat(browser.speed).isEqualTo(1.5)
    assertThat(browser.preservesPitch).isTrue()
    assertThat(browser.elementCount).isEqualTo(1)
  }

  @Test
  fun onlyReportsTheCurrentEpisodesEndAndReleasesCallbacks() {
    player.load("episode-1.mp3")
    browser.prepare(30.0)
    player.play()
    browser.startPlaying()
    browser.finish()

    assertThat(player.state.value.hasEnded).isTrue()
    assertThat(player.state.value.isPlaying).isFalse()

    player.load("episode-2.mp3")
    browser.prepare(40.0)
    browser.dispatchEnded()

    assertThat(player.state.value.hasEnded).isFalse()

    player.close()
    browser.advance(8.0)
    browser.rejectPlay(0, "Disposed player")

    assertThat(browser.listenerCount).isEqualTo(0)
    assertThat(player.state.value).isEqualTo(AudioPlayer.State())
  }
}
