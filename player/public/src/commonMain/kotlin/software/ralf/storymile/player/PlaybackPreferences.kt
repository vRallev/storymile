package software.ralf.storymile.player

import kotlinx.coroutines.flow.StateFlow

/** Playback preferences for the active profile. Queue feed URLs identify shows. */
interface PlaybackPreferences {
  /** Current profile settings and saved show speeds. */
  val state: StateFlow<State>

  /** Saves the nearest supported tenth between 0.5 and 2.0. Nonfinite values are ignored. */
  fun setDefaultSpeed(speed: Float)

  /** Overrides the speed for [feedUrl], or restores inheritance when [speed] is null. */
  fun setShowSpeed(feedUrl: String, speed: Float?)

  /** Changes how playback times are displayed without changing media positions. */
  fun setAdjustTimesForSpeed(enabled: Boolean)

  /** Sets the interval for both skip buttons. Ignores values outside [skipIntervalsInSeconds]. */
  fun setSkipIntervalSeconds(seconds: Int)

  /** Sets how far to rewind on resume. Ignores values outside [rewindOnResumeOptionsInSeconds]. */
  fun setRewindOnResumeSeconds(seconds: Int)

  /** Playback options shared by Settings and the player. */
  companion object {
    /** Supported skip intervals in display order. */
    val skipIntervalsInSeconds: List<Int> = listOf(5, 10, 15, 30, 60)

    /** Interval to use when the profile has no supported selection. */
    const val DEFAULT_SKIP_INTERVAL_SECONDS = 15

    /** Supported rewind durations in display order. Zero disables automatic rewind. */
    val rewindOnResumeOptionsInSeconds: List<Int> = listOf(0, 5, 10, 15, 20, 25, 30)

    /** Automatic rewind is off until the listener enables it. */
    const val DEFAULT_REWIND_ON_RESUME_SECONDS = 0
  }

  /** One profile's playback preferences. */
  data class State(
    /** Rate used by shows without an override. */
    val defaultSpeed: Float = 1f,
    /** Explicit rates by feed URL, including overrides equal to [defaultSpeed]. */
    val showSpeeds: Map<String, Float> = emptyMap(),
    /** Seconds to skip in either direction for all shows. */
    val skipIntervalSeconds: Int = DEFAULT_SKIP_INTERVAL_SECONDS,
    /** Seconds to rewind after a pause of at least five minutes or a cold start. */
    val rewindOnResumeSeconds: Int = DEFAULT_REWIND_ON_RESUME_SECONDS,
    /** False while the initial read is pending. A failed read allows playback with the default. */
    val isRewindOnResumeReady: Boolean = true,
    /** Whether the player shows listening times at the current playback speed. */
    val adjustTimesForSpeed: Boolean = false,
  )
}
