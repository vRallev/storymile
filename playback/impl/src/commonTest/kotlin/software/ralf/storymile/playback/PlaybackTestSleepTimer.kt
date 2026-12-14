package software.ralf.storymile.playback

import kotlin.time.Duration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import software.ralf.storymile.sleeptimer.SleepTimer
import software.ralf.storymile.sleeptimer.SleepTimer.State

/** Changes time only when the test supplies a new reading. */
internal class PlaybackTestSleepTimer : SleepTimer {
  override val state: StateFlow<State>
    field = MutableStateFlow<State>(State.Off)

  override fun start(duration: Duration) {
    state.value = State.Countdown(remaining = duration, duration = duration)
  }

  override fun endOfEpisode() {
    state.value = State.EndOfEpisode
  }

  override fun extend(duration: Duration) {
    val current = state.value as? State.Countdown ?: return
    state.value =
      State.Countdown(
        remaining = current.remaining + duration,
        duration = current.duration + duration,
      )
  }

  override fun cancel() {
    state.value = State.Off
  }

  fun tick(remaining: Duration) {
    val current = state.value as State.Countdown
    state.value = current.copy(remaining = remaining)
  }
}
