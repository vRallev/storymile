package software.ralf.storymile.podcastshows

import software.ralf.storymile.discovery.DiscoveredPodcast
import software.ralf.storymile.podcast.PodcastFeed

sealed interface ShowSelection {
  data class Discovery(
    val initialPodcast: DiscoveredPodcast,
    val podcasts: List<DiscoveredPodcast>,
  ) : ShowSelection

  data class Saved(val initialShow: PodcastFeed) : ShowSelection

  /** The episode supplies the original subscription URL and a title while the feed loads. */
  data class Feed(val feedUrl: String, val title: String) : ShowSelection
}
