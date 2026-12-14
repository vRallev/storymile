package software.ralf.storymile.podcast

/** A playable episode with its show metadata, independent of queue or library membership. */
data class EpisodeSnapshot(
  /** Feed URL that identifies the show. Together with the episode ID, it identifies the entry. */
  val feedUrl: String,
  /** Show title displayed with the episode. */
  val podcastTitle: String,
  /** Episode artwork with show artwork as a fallback. */
  val artworkUrl: String?,
  /** Episode metadata and its playable enclosure. */
  val episode: PodcastEpisode,
) {
  /** Identity used for lookups independently of the episode's display metadata. */
  val episodeKey: EpisodeKey = EpisodeKey(feedUrl = feedUrl, sourceEpisodeId = episode.id)
}
