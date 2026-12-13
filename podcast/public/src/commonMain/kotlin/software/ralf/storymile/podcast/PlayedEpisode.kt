package software.ralf.storymile.podcast

import kotlin.time.Instant

/** An episode in the current profile's listening history. */
data class PlayedEpisode(
  /** Stable identity for removal, including after a feed changes its episode GUID. */
  val episodeId: LocalEpisodeId,
  /** Time of the most recent playback start. */
  val lastPlayedAt: Instant,
  /** The latest stored metadata for this episode and its show. */
  val snapshot: EpisodeSnapshot,
)
