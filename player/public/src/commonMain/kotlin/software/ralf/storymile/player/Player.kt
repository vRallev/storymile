package software.ralf.storymile.player

import kotlinx.coroutines.flow.StateFlow
import software.ralf.storymile.podcast.QueuedEpisode

/** Plays the current user's Library Queue. */
interface Player {
  /** Current selection and audio state. */
  val state: StateFlow<State>

  /** Pauses, resumes, retries failed audio, or restarts a completed queue. */
  fun togglePlayback()

  /** Resumes a queued [episode] at its saved position. A completed episode starts at zero. */
  fun play(episode: QueuedEpisode)

  /**
   * Seeks in the loaded episode, clamping to its known duration. While the source is preparing,
   * keeps the latest request and applies it when the source is ready.
   */
  fun seekTo(positionMillis: Long)

  /** Changes playback speed from 0.75 to 2 times normal, preserving pitch. */
  fun setSpeed(speed: Float)

  /** A snapshot shared by all playback controls. */
  data class State(
    /** Current episode title, or null when no episode is selected. */
    val title: String? = null,
    /** Source position in milliseconds, including the saved position before playback starts. */
    val positionMillis: Long = 0,
    /** Duration in milliseconds. Uses the feed's duration until the source reports one. */
    val durationMillis: Long = 0,
    /** Whether the transport is currently producing audio. */
    val isPlaying: Boolean = false,
    /** Session-only playback speed, initially normal. */
    val speed: Float = 1f,
    /** Whether playback reached the end of the queue. */
    val isComplete: Boolean = false,
    /** Whether the current source is ready for seeking. */
    val isReady: Boolean = false,
    /** Playback failure, or null when no failure is present. */
    val error: String? = null,
    /** Selected Library Queue entry, or null if the queue is empty. */
    val episode: QueuedEpisode? = null,
    /** Entries still to play in the current pass, in queue order. */
    val upcomingEpisodes: List<QueuedEpisode> = emptyList(),
    /** Whether audio should play when ready, including while it is preparing. */
    val playWhenReady: Boolean = false,
    /** Whether the system is preventing playback, for example after a loss of audio focus. */
    val isPlaybackSuppressed: Boolean = false,
    /** Requested seek position until the transport reports the position it applied. */
    val requestedSeekPositionMillis: Long? = null,
    /** Latest accepted seek request, including after the transport applies it. */
    val seekRequestId: Int = 0,
  )
}
