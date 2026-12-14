package software.ralf.storymile.database

import androidx.room3.Embedded
import software.ralf.storymile.podcast.EpisodeSnapshot

data class StoredEpisode(
  @Embedded val episode: EpisodeEntity,
  val feedUrl: String,
  val podcastTitle: String,
  val showArtworkUrl: String?,
) {
  fun toSnapshot(): EpisodeSnapshot =
    EpisodeSnapshot(
      feedUrl = feedUrl,
      podcastTitle = podcastTitle,
      artworkUrl = episode.artworkUrl ?: showArtworkUrl,
      episode = episode.toPodcastEpisode(),
    )
}
