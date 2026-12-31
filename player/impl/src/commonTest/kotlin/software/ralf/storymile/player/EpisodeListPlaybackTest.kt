package software.ralf.storymile.player

import app.cash.turbine.test
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isTrue
import kotlin.test.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import software.ralf.storymile.database.EpisodeProgressDatabase
import software.ralf.storymile.player.testing.FakePlaybackPreferences
import software.ralf.storymile.player.testing.PreviewTestPlayer
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.podcast.EpisodeProgress
import software.ralf.storymile.podcast.EpisodeProgressRepository
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.LocalEpisodeId

class EpisodeListPlaybackTest {
  private val player = PreviewTestPlayer()
  private val preferences = FakePlaybackPreferences()
  private val checkpoints = Checkpoints()
  private val episode = player.run {
    showPreview()
    val current = checkNotNull(state.value.episode)
    hidePreview()
    current.copy(episode = current.episode.copy(duration = 100.seconds))
  }
  private val checkpoint =
    EpisodeProgress(episodeId = LocalEpisodeId(1), position = 25.seconds, isCompleted = false)

  @Test
  fun `live playback follows seeks and pauses without animating other feeds`() = runTest {
    val list = playback()
    val audio = Player.State(episode = episode, isReady = true, durationMillis = 120_000)
    list.progress(episode).test {
      assertThat(awaitItem()).isNull()
      player.publish(audio.copy(episode = episode.copy(feedUrl = "other"), isPlaying = true))
      runCurrent()
      expectNoEvents()

      player.publish(audio.copy(isPlaying = true, positionMillis = 30_000))
      val playing = checkNotNull(awaitItem())
      assertThat(playing.fraction).isEqualTo(0.25f)
      assertThat(playing.remaining).isEqualTo(90.seconds)
      assertThat(playing.isPlaying).isTrue()
      player.publish(audio.copy(positionMillis = 30_000, requestedSeekPositionMillis = 12_500))
      val paused = checkNotNull(awaitItem())
      assertThat(paused.isPlaying).isFalse()
      assertThat(paused.remaining).isEqualTo(107_500.milliseconds)
      player.publish(audio.copy(positionMillis = 750))
      assertThat(awaitItem()?.remaining).isEqualTo(119_250.milliseconds)
      player.publish(audio)
      assertThat(awaitItem()).isNull()
    }
  }

  @Test
  fun `pending queue changes override saved progress and speed changes affect only time left`() =
    runTest {
      val list = playback()
      list.progress(episode).test {
        assertThat(awaitItem()).isNull()
        checkpoints.storedProgress.value = mapOf(episode.episodeKey to checkpoint)
        assertThat(awaitItem()?.remaining).isEqualTo(75.seconds)
        preferences.setShowSpeed(feedUrl = episode.feedUrl, speed = 1.5f)
        preferences.setAdjustTimesForSpeed(true)
        val faster = checkNotNull(awaitItem())
        assertThat(faster.remaining).isEqualTo(50.seconds)
        assertThat(faster.fraction).isEqualTo(0.25f)

        checkpoints.queuedProgress.value =
          mapOf(episode.episodeKey to checkpoint.copy(isCompleted = true))
        assertThat(checkNotNull(awaitItem()).isCompleted).isTrue()
        player.publish(Player.State(episode = episode))
        runCurrent()
        expectNoEvents()
        player.publish(Player.State(episode = episode, isPlaying = true))
        assertThat(checkNotNull(awaitItem()).isCompleted).isFalse()
      }
    }

  @Test
  fun `fractional speed preserves exact minute boundaries`() = runTest {
    preferences.setShowSpeed(feedUrl = episode.feedUrl, speed = 1.3f)
    preferences.setAdjustTimesForSpeed(true)
    playback().progress(episode).test {
      assertThat(awaitItem()).isNull()
      checkpoints.storedProgress.value =
        mapOf(episode.episodeKey to checkpoint.copy(position = 22.seconds))
      assertThat(awaitItem()?.remaining).isEqualTo(60.seconds)
    }
  }

  @Test
  fun `missing and stale feed durations never imply completion`() = runTest {
    val list = playback()
    checkpoints.storedProgress.value = mapOf(episode.episodeKey to checkpoint)
    list.progress(episode.copy(episode = episode.episode.copy(duration = null))).test {
      assertThat(awaitItem()).isNull()
      val row = checkNotNull(awaitItem())
      assertThat(row.fraction).isNull()
      assertThat(row.remaining).isNull()
    }
    list.progress(episode.copy(episode = episode.episode.copy(duration = 5.seconds))).test {
      val row = checkNotNull(awaitItem())
      assertThat(row.remaining).isNull()
      assertThat(row.isCompleted).isFalse()
    }
  }

  private fun TestScope.playback(): EpisodeListPlayback =
    EpisodeListPlaybackImpl(
      player = player,
      preferences = preferences,
      repository = checkpoints.repository,
      database = checkpoints,
      coroutineScope = backgroundScope,
    )

  private class Checkpoints : EpisodeProgressDatabase {
    override val storedProgress = MutableStateFlow(emptyMap<EpisodeKey, EpisodeProgress>())
    override val queuedProgress = MutableStateFlow(emptyMap<EpisodeKey, EpisodeProgress>())

    val repository =
      object : EpisodeProgressRepository {
        override val queuedProgress = this@Checkpoints.queuedProgress

        override fun saveProgress(episode: EpisodeSnapshot, progress: EpisodeProgress) =
          error("Unexpected write")
      }

    override suspend fun saveProgress(episode: EpisodeSnapshot, progress: EpisodeProgress) =
      error("Unexpected write")
  }
}
