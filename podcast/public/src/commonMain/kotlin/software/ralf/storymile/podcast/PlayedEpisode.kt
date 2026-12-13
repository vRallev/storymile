package software.ralf.storymile.podcast

import kotlin.time.Instant

/** An episode in the current profile's listening history. */
data class PlayedEpisode(
  /** Stable identity for removal, including after a feed changes its episode GUID. */
  val episodeId: LocalEpisodeId,
  /** Time of the most recent playback start. */
  val lastPlayedAt: Instant,
  /** URL of the show's feed. */
  val feedUrl: String,
  /** Show title displayed with the episode. */
  val podcastTitle: String,
  /** Episode artwork with show artwork as a fallback. */
  val artworkUrl: String?,
  /** Stored episode details and playable enclosure. */
  val episode: PodcastEpisode,
)
