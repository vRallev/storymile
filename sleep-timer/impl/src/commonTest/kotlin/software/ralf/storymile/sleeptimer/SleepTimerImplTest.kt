package software.ralf.storymile.sleeptimer

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isInstanceOf
import assertk.assertions.isTrue
import kotlin.test.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.asClock
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.buildTestScope
import software.ralf.app.platform.scope.coroutine.destroyAndWait
import software.ralf.app.platform.scope.runTestWithScope
import software.ralf.storymile.player.Player
import software.ralf.storymile.player.testing.FakePlayer
import software.ralf.storymile.player.testing.PreviewTestPlayer
import software.ralf.storymile.podcast.LocalEpisodeId
import software.ralf.storymile.sleeptimer.SleepTimer.State

class SleepTimerImplTest {
  private val player = FakePlayer()
  private val queue = PreviewTestPlayer().apply { showPreview() }.state.value.queuedEpisodes
  private val first =
    Player.State(
      episode = queue.first(),
      queuedEpisodes = queue,
      localEpisodeId = LocalEpisodeId(1),
      playWhenReady = true,
      isPlaying = true,
      isReady = true,
    )
  private val second = first.copy(episode = queue[1], localEpisodeId = LocalEpisodeId(2))

  @Test
  fun `the countdown includes pauses and buffering across episodes at any speed`() =
    runTestWithScope { scope ->
      val timer = timer(scope)
      player.publish(first.copy(speed = 2f))
      timer.start(4.seconds)
      advanceTimeBy(1.seconds)
      runCurrent()
      assertThat(timer.state.value)
        .isEqualTo(State.Countdown(remaining = 3.seconds, duration = 4.seconds))

      player.publish(first.copy(isPlaying = false, playWhenReady = false))
      advanceTimeBy(1.seconds)
      player.publish(second)
      advanceTimeBy(1.seconds)
      player.publish(second.copy(isPlaying = false, isReady = false))
      advanceTimeBy(1.seconds)
      assertThat(player.pauseCount).isEqualTo(0)
      runCurrent()
      assertThat(timer.state.value).isEqualTo(State.Off)
      assertThat(player.pauseCount).isEqualTo(1)

      player.publish(second)
      advanceTimeBy(5.seconds)
      assertThat(player.pauseCount).isEqualTo(1)
    }

  @Test
  fun `extending between ticks adds time to the original deadline`() = runTestWithScope { scope ->
    val timer = timer(scope)
    timer.start(3.seconds)
    advanceTimeBy(1_500.milliseconds)
    timer.extend(2.seconds)
    runCurrent()
    assertThat(timer.state.value)
      .isInstanceOf<State.Countdown>()
      .transform { it.duration }
      .isEqualTo(5.seconds)

    // The old deadline must pass without a pause. The extension keeps the partial second.
    advanceTimeBy(3_500.milliseconds)
    assertThat(player.pauseCount).isEqualTo(0)
    runCurrent()
    assertThat(player.pauseCount).isEqualTo(1)
    assertThat(timer.state.value).isEqualTo(State.Off)
  }

  @Test
  fun `changing modes replaces the previous stop and cancel removes the new one`() =
    runTestWithScope { scope ->
      val timer = timer(scope)
      timer.start(2.seconds)
      advanceTimeBy(1.seconds)
      timer.endOfEpisode()
      advanceTimeBy(2.seconds)
      assertThat(player.pauseCount).isEqualTo(0)
      assertThat(player.pausesAtEndOfEpisode).isTrue()

      timer.start(2.seconds)
      runCurrent()
      assertThat(player.pausesAtEndOfEpisode).isFalse()
      timer.cancel()
      advanceTimeBy(3.seconds)
      assertThat(timer.state.value).isEqualTo(State.Off)
      assertThat(player.pauseCount).isEqualTo(0)
    }

  @Test
  fun `emptying and immediately refilling the queue cancels the countdown`() =
    runTestWithScope { scope ->
      val timer = timer(scope)
      timer.start(2.seconds)
      advanceTimeBy(1.seconds)
      player.publish(Player.State())
      player.publish(second)
      runCurrent()
      assertThat(timer.state.value).isEqualTo(State.Off)
      advanceTimeBy(2.seconds)
      assertThat(player.pauseCount).isEqualTo(0)
    }

  @Test
  fun `end of episode survives a new feed GUID and clears on confirmed completion`() =
    runTestWithScope { scope ->
      val timer = timer(scope)
      timer.endOfEpisode()
      val refreshed = queue.first().copy(episode = queue.first().episode.copy(id = "new-guid"))
      val current =
        first.copy(episode = refreshed, queuedEpisodes = listOf(refreshed) + queue.drop(1))
      player.publish(current)
      runCurrent()
      assertThat(timer.state.value).isEqualTo(State.EndOfEpisode)
      assertThat(player.pausesAtEndOfEpisode).isTrue()

      player.publish(current.copy(isPlaying = false, playWhenReady = false, isComplete = true))
      runCurrent()
      assertThat(timer.state.value).isEqualTo(State.Off)
      assertThat(player.pausesAtEndOfEpisode).isFalse()
      assertThat(player.pauseCount).isEqualTo(0)
    }

  @Test
  fun `switching episodes and immediately returning cancels end of episode`() =
    runTestWithScope { scope ->
      val timer = timer(scope)
      timer.endOfEpisode()
      runCurrent()
      player.publish(second)
      player.publish(first)
      runCurrent()
      assertThat(timer.state.value).isEqualTo(State.Off)
      assertThat(player.pausesAtEndOfEpisode).isFalse()
    }

  @Test
  fun `a countdown cannot pause playback after its profile closes`() = runTest {
    val scope = Scope.buildTestScope(this)
    val timer = timer(scope)
    timer.start(2.seconds)
    advanceTimeBy(1.seconds)
    scope.destroyAndWait()
    advanceTimeBy(2.seconds)
    assertThat(player.pauseCount).isEqualTo(0)
  }

  private fun TestScope.timer(scope: Scope): SleepTimer {
    player.publish(first)
    val timer: SleepTimer =
      SleepTimerImpl(
          player = player,
          clock = testScheduler.timeSource.asClock(Instant.fromEpochMilliseconds(0)),
          mainDispatcher = StandardTestDispatcher(testScheduler),
        )
        .also { scope.register(it) }
    runCurrent()
    return timer
  }
}
