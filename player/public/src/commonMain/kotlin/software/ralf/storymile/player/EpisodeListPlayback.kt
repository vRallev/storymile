package software.ralf.storymile.player

import kotlin.time.Duration
import kotlinx.coroutines.flow.StateFlow
import software.ralf.storymile.podcast.EpisodeSnapshot

/** Read-only playback state for visible episode rows in the current profile. */
interface EpisodeListPlayback {
  /** Observe the live position or resume checkpoint for [episode]. Null means unplayed. */
  fun progress(episode: EpisodeSnapshot): StateFlow<Progress?>

  /** A row can show the playing indicator even before the source reports a duration. */
  data class Progress(
    /** Fraction played on the source timeline, or null if its length is unknown. */
    val fraction: Float?,
    /** Listening time left, adjusted for speed when enabled. Null for unknown durations. */
    val remaining: Duration?,
    /** True only while audio for this episode is playing. */
    val isPlaying: Boolean,
    /** A completed checkpoint stays played until the listener starts over. */
    val isCompleted: Boolean,
  )
}
