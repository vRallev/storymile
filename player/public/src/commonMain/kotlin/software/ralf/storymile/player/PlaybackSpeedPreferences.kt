package software.ralf.storymile.player

import kotlinx.coroutines.flow.StateFlow

/** Playback speeds saved in the active profile. Each show is identified by its queue feed URL. */
interface PlaybackSpeedPreferences {
  /** Profile default and saved show overrides. */
  val state: StateFlow<State>

  /** Saves the nearest supported tenth between 0.5 and 2.0. Nonfinite values are ignored. */
  fun setDefaultSpeed(speed: Float)

  /** Overrides the speed for [feedUrl], or restores inheritance when [speed] is null. */
  fun setShowSpeed(feedUrl: String, speed: Float?)

  /** One profile's playback preferences. */
  data class State(
    /** Rate used by shows without an override. */
    val defaultSpeed: Float = 1f,
    /** Explicit rates by feed URL, including overrides equal to [defaultSpeed]. */
    val showSpeeds: Map<String, Float> = emptyMap(),
  )
}
