package software.ralf.storymile.podcastshows

import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.atomicArrayOfNulls
import software.ralf.app.platform.presenter.BaseModel
import software.ralf.storymile.player.EpisodeListPlayback
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.PodcastEpisode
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
  /** Visible rows observe playback here. Null keeps the original episode durations. */
  val playback: EpisodeListPlayback? = null,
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

/**
 * Returns the first [limit] episodes in feed order. Use the original [feedUrl] after redirects.
 * Reading the same index again returns the same row and actions.
 */
@OptIn(ExperimentalAtomicApi::class)
fun PodcastFeed.episodeRows(
  feedUrl: String = this.feedUrl,
  limit: Int = Int.MAX_VALUE,
  onPlay: (EpisodeSnapshot) -> Unit,
  onSelect: (EpisodeSnapshot) -> Unit,
): List<EpisodesModel.Episode> {
  fun row(episode: PodcastEpisode): EpisodesModel.Episode {
    val details = snapshot(episode = episode, feedUrl = feedUrl)
    return EpisodesModel.Episode(
      details = details,
      onClick = { onSelect(details) },
      onPlay = { onPlay(details) },
    )
  }

  // Discovery requests one recommendation and always consumes it immediately.
  require(limit >= 0)
  val count = minOf(episodes.size, limit)
  if (count <= 1) {
    return if (count == 0) emptyList() else listOf(row(episodes.first()))
  }

  // Snapshot the order now so a later read selects the original episode.
  val source = episodes.take(count)
  return object : AbstractList<EpisodesModel.Episode>(), RandomAccess {
    override val size = source.size

    // LazyColumn requests keys beyond the visible rows. Pay for each snapshot only on first use.
    private val rows = atomicArrayOfNulls<EpisodesModel.Episode>(size)

    override fun get(index: Int): EpisodesModel.Episode {
      rows.loadAt(index)?.let {
        return it
      }
      val candidate = row(source[index])
      // Presenter and renderer can read the same index concurrently. Keep the first published row.
      return if (rows.compareAndSetAt(index, expectedValue = null, newValue = candidate)) {
        candidate
      } else {
        checkNotNull(rows.loadAt(index))
      }
    }
  }
}
