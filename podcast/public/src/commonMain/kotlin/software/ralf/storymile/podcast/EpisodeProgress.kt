package software.ralf.storymile.podcast

/** The listener's last confirmed position in an episode. */
data class EpisodeProgress(
  /** Profile-local episode row. It stays the same when a feed refresh updates the source ID. */
  val episodeId: LocalEpisodeId,
  /** Position on the source timeline, independent of playback speed. */
  val positionMillis: Long,
  /** Whether playback reached the end. A completed episode replays from the beginning. */
  val isCompleted: Boolean,
)
