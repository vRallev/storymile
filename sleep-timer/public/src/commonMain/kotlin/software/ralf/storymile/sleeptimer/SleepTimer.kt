package software.ralf.storymile.sleeptimer

import kotlin.time.Duration
import kotlinx.coroutines.flow.StateFlow

/** Pauses playback once for the active profile. An empty queue clears the timer. */
interface SleepTimer {
  /** The current mode and time left, shared by all playback controls. */
  val state: StateFlow<State>

  /**
   * Replaces the timer. [duration] includes time spent paused or buffering at any playback speed.
   */
  fun start(duration: Duration)

  /** Pauses before the next episode plays. Selecting another episode cancels this request. */
  fun endOfEpisode()

  /** Adds [duration] to an active countdown. Does nothing in other modes. */
  fun extend(duration: Duration)

  /** Clears the timer without changing playback. */
  fun cancel()

  /** The rule that will pause playback. */
  sealed interface State {
    /** Playback follows the queue without a timer. */
    data object Off : State

    /** Playback stops when the selected episode finishes, even if its duration is unknown. */
    data object EndOfEpisode : State

    /** A countdown that continues across episode changes. */
    data class Countdown(
      /** Time until playback pauses, updated every second. */
      val remaining: Duration,
      /** The selected duration plus any extensions. */
      val duration: Duration,
    ) : State
  }
}
