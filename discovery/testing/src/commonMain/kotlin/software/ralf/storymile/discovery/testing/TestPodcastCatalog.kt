package software.ralf.storymile.discovery.testing

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import software.ralf.storymile.discovery.PodcastDiscoveryRepository
import software.ralf.storymile.discovery.PodcastDiscoveryRepository.State

/** Drives catalog updates and records the requests from Discovery and show presenters. */
class TestPodcastCatalog : PodcastDiscoveryRepository {
  private val lookups = mutableMapOf<String, MutableStateFlow<State>>()
  /** Catalog pages keyed by feed URL and RSS GUID, populated before or after a lookup. */
  val episodeLinks = mutableMapOf<Pair<String, String>, MutableStateFlow<String?>>()
  val lookedUp = mutableListOf<String>()
  val refreshedLookups = mutableListOf<String>()
  var response: State = State.Success(emptyList())
  val pending = mutableMapOf<String, MutableStateFlow<State>>()
  val queries = mutableListOf<String>()
  var refreshRequests = 0
  override val popular: StateFlow<State>
    field = MutableStateFlow<State>(State.Success(emptyList()))

  fun updatePopular(state: State) {
    popular.value = state
  }

  override fun refresh() {
    refreshRequests++
    popular.value = State.Loading
  }

  override fun lookup(id: String): StateFlow<State> {
    lookedUp += id
    return lookups.getOrPut(id) { MutableStateFlow(State.Success(emptyList())) }
  }

  override fun episodeLink(
    feedUrl: String,
    podcastTitle: String,
    guid: String,
  ): StateFlow<String?> = episodeLinks.getOrPut(feedUrl to guid) { MutableStateFlow(null) }

  override fun refresh(id: String) {
    refreshedLookups += id
    updateLookup(id, State.Loading)
  }

  fun updateLookup(id: String, state: State) {
    lookups.getOrPut(id) { MutableStateFlow(State.Success(emptyList())) }.value = state
  }

  override fun search(query: String, scope: CoroutineScope): StateFlow<State> {
    queries += query
    return pending[query] ?: MutableStateFlow(response)
  }
}
