package software.ralf.storymile.database

import androidx.room3.Embedded
import androidx.room3.Relation
import software.ralf.storymile.podcast.PodcastEpisode
import software.ralf.storymile.podcast.PodcastFeed

data class StoredPodcast(
  @Embedded val show: ShowEntity,
  @Relation(parentColumns = ["id"], entityColumns = ["showId"]) val episodes: List<EpisodeEntity>,
) {
  fun toPodcast(): PodcastFeed =
    PodcastFeed(
      feedUrl = show.feedUrl,
      title = show.title,
      description = show.description,
      author = show.author,
      artworkUrl = show.artworkUrl,
      link = show.link,
      episodes = feedEpisodes(),
    )

  private fun feedEpisodes(): List<PodcastEpisode> {
    // Feed refreshes assign consecutive positions. Room can return rows in any order.
    val ordered = arrayOfNulls<EpisodeEntity>(episodes.size)
    var count = 0
    for (episode in episodes) {
      val position = episode.feedPosition ?: continue
      if (position !in ordered.indices || ordered[position] != null) {
        // Keep the stable sort for out-of-range or repeated positions.
        return episodes
          .filter { it.feedPosition != null }
          .sortedBy { it.feedPosition }
          .map { it.toPodcastEpisode() }
      }
      ordered[position] = episode
      count++
    }
    return ordered.mapNotNullTo(ArrayList(count)) { it?.toPodcastEpisode() }
  }
}
