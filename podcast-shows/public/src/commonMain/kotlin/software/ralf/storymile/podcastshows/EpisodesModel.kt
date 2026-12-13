package software.ralf.storymile.podcastshows

import software.ralf.app.platform.presenter.BaseModel
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.PodcastFeed

/** Feed episodes and their loading state for a show or a set of recommendations. */
data class EpisodesModel(
  /** Episodes in display order. A partial list can be shown while another feed loads. */
  val episodes: List<Episode>,
  /** True while any requested episode list is loading. */
  val loading: Boolean,
  /** True when an episode list failed to load. */
  val failed: Boolean,
  /** Retries failed requests. */
  val onRetry: () -> Unit,
) : BaseModel {
  /** Episode metadata and actions for its row. */
  data class Episode(
    /** Metadata for the row and episode detail. */
    val details: EpisodeSnapshot,
    /** Opens the episode. */
    val onClick: () -> Unit,
    /** Starts playback for this episode. */
    val onPlay: () -> Unit,
  ) {
    /** Identifies the episode across feeds. */
    val key: String = details.episodeKey.encode()
  }
}

/** Builds rows in feed order. Pass the original subscription URL when the feed redirects. */
fun PodcastFeed.episodeRows(
  feedUrl: String = this.feedUrl,
  limit: Int = Int.MAX_VALUE,
  onPlay: (EpisodeSnapshot) -> Unit,
  onSelect: (EpisodeSnapshot) -> Unit,
): List<EpisodesModel.Episode> =
  episodes
    .asSequence()
    .take(limit)
    .map { episode ->
      val details = snapshot(episode = episode, feedUrl = feedUrl)
      EpisodesModel.Episode(
        details = details,
        onClick = { onSelect(details) },
        onPlay = { onPlay(details) },
      )
    }
    .toList()
