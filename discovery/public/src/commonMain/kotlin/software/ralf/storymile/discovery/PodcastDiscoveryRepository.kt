package software.ralf.storymile.discovery

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

/** Finds podcasts and shares recommendations across discovery screens in the app session. */
interface PodcastDiscoveryRepository {
  /**
   * Loads recommendations on first collection, then refreshes one hour after each completed fetch.
   * Shares the latest state across collectors. Refreshes continue until the app session ends, even
   * without collectors.
   */
  val popular: StateFlow<State>

  /**
   * Shares metadata by ID, with cached chart, search, or feed data available immediately. On first
   * collection, resolves a missing feed URL and fills a missing description from the feed. Retains
   * metadata during loading or failures. Uses the hourly refresh policy of [popular]. Success
   * contains zero or one podcast; a null description means missing or not yet loaded.
   */
  fun lookup(id: String): StateFlow<State>

  /**
   * Returns a catalog episode page only for an exact [feedUrl] and RSS [guid] match. Uses
   * [podcastTitle] to find the show if its catalog ID is unknown. A null value means the lookup is
   * pending, failed, or produced no match. Collecting starts a shared lookup for the feed.
   */
  fun episodeLink(feedUrl: String, podcastTitle: String, guid: String): StateFlow<String?>

  /**
   * Refreshes a podcast's catalog lookup and known feed, restarting their hourly intervals. Defers
   * work until the first collection of [lookup].
   */
  fun refresh(id: String)

  /**
   * Starts an uncached search in [scope]. Cancel the scope when [query] changes. The result moves
   * from [State.Loading] to [State.Success] or [State.Error]. A blank query returns no matches.
   * Successful searches supply metadata for [lookup].
   */
  fun search(query: String, scope: CoroutineScope): StateFlow<State>

  /**
   * Requests fresh recommendations and restarts the hourly interval. Replaces an active fetch.
   * Before the first collection of [popular], defers the request until collection starts.
   */
  fun refresh()

  /** Recommendations, search results, or metadata for one show. */
  sealed interface State {
    /** The initial state or a fetch in progress. */
    data object Loading : State

    /** The last request failed. */
    data object Error : State

    /** The request succeeded, possibly with no matches. */
    data class Success(
      /** Available podcasts, including cached descriptions when supplied by [lookup]. */
      val podcasts: List<DiscoveredPodcast>,
    ) : State
  }
}
