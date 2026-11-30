package software.ralf.storymile.podcast

import kotlin.time.Duration

/** The listener's last confirmed position in an episode. */
data class EpisodeProgress(
  /** Profile-local episode row. It stays the same when a feed refresh updates the source ID. */
  val episodeId: LocalEpisodeId,
  /** Elapsed time on the source timeline. Checkpoints are stored to millisecond precision. */
  val position: Duration,
  /** Whether playback reached the end. A completed episode replays from the beginning. */
  val isCompleted: Boolean,
) {
  init {
    require(position.isFinite() && !position.isNegative()) {
      "A playback position must be finite and nonnegative."
    }
  }
}
