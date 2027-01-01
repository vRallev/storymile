package software.ralf.storymile.discovery

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.SingleIn
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import software.ralf.storymile.discovery.PodcastDiscoveryRepository.State
import software.ralf.storymile.http.HttpResponse
import software.ralf.storymile.podcast.PodcastFeedRepository
import software.ralf.storymile.podcast.PodcastFeedRepository.State as FeedState
import software.ralf.storymile.util.HtmlDescription

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class PodcastDiscoveryRepositoryImpl(
  private val service: PodcastDiscoveryService,
  private val feeds: PodcastFeedRepository,
  @ForScope(AppScope::class) private val coroutineScope: CoroutineScope,
) : PodcastDiscoveryRepository {
  private val refreshRequests = MutableStateFlow(0)
  private val lookups = MutableStateFlow<Map<String, LookupEntry>>(emptyMap())

  private val episodeLinks =
    CatalogEpisodeLinks(service = service, scope = coroutineScope) { feedUrl ->
      // Discovery already knows the catalog ID for shows opened from search or the charts.
      lookups.value.values.firstNotNullOfOrNull { it.idForFeed(feedUrl) }
    }

  override val popular: StateFlow<State> =
    refreshRequests
      .transformLatest {
        while (true) {
          emit(State.Loading)
          emit(loadCatalog { service.popular() })
          delay(1.hours)
        }
      }
      .stateIn(coroutineScope, SharingStarted.Lazily, State.Loading)

  override fun episodeLink(
    feedUrl: String,
    podcastTitle: String,
    guid: String,
  ): StateFlow<String?> =
    episodeLinks.link(feedUrl = feedUrl, podcastTitle = podcastTitle, guid = guid)

  override fun lookup(id: String): StateFlow<State> = lookupEntry(id).observe()

  override fun refresh(id: String) {
    lookupEntry(id).refreshRequests.update { it + 1 }
  }

  override fun search(query: String, scope: CoroutineScope): StateFlow<State> {
    // Each screen owns its search. Canceling it must not stop shared recommendations or lookups.
    return flow { emit(loadCatalog { service.search(query) }) }
      .stateIn(scope, SharingStarted.Eagerly, State.Loading)
  }

  override fun refresh() {
    refreshRequests.update { it + 1 }
  }

  private fun lookupEntry(id: String): LookupEntry =
    lookups.updateAndGet { if (id in it) it else it + (id to LookupEntry(id)) }.getValue(id)

  private fun rememberPodcasts(podcasts: List<DiscoveredPodcast>) {
    val entries = lookups.updateAndGet { cached ->
      if (podcasts.all { it.id in cached }) {
        cached
      } else {
        cached.toMutableMap().apply {
          podcasts.forEach { podcast ->
            val _ = getOrPut(podcast.id) { LookupEntry(podcast.id) }
          }
        }
      }
    }
    podcasts.forEach { entries.getValue(it.id).remember(it) }
  }

  private suspend fun load(request: suspend () -> HttpResponse<List<DiscoveredPodcast>>): State {
    return try {
      when (val response = request()) {
        is HttpResponse.Success -> State.Success(response.data)
        else -> State.Error
      }
    } catch (exception: Exception) {
      if (exception is CancellationException) {
        throw exception
      }
      State.Error
    }
  }

  /** A superseded request must not replace metadata published by a newer catalog. */
  private suspend fun loadCatalog(
    request: suspend () -> HttpResponse<List<DiscoveredPodcast>>,
  ): State {
    val result = load(request)
    currentCoroutineContext().ensureActive()
    if (result is State.Success) {
      rememberPodcasts(result.podcasts)
    }
    return result
  }

  private inner class LookupEntry(private val id: String) {
    val refreshRequests = MutableStateFlow(0)

    // Keep catalog summaries distinct from RSS descriptions so RSS updates stay observed.
    private val metadata = MutableStateFlow<DiscoveredPodcast?>(null)

    // Most catalog rows never get opened. Build their lookup state only on first access.
    private val observation = lazy {
      val result = MutableStateFlow<State>(State.Loading)
      coroutineScope.launch {
        result.subscriptionCount.first { it > 0 }
        launch { observeDescription() }
        refreshRequests.collectLatest { refresh ->
          if (refresh > 0) {
            metadata.value?.feedUrl?.let { feeds.refresh(it) }
          }
          if (refresh > 0 || metadata.value?.feedUrl == null) {
            loadMetadata()
          }
          while (true) {
            delay(1.hours)
            loadMetadata()
          }
        }
      }
      result
    }

    private val state: MutableStateFlow<State> by observation

    /** Read only known metadata. Opening an episode must never start other show lookups. */
    fun idForFeed(feedUrl: String): String? = id.takeIf { metadata.value?.feedUrl == feedUrl }

    fun observe(): StateFlow<State> {
      // Initialize first so concurrent catalog updates also publish to this lookup.
      val result = state
      publishMetadata()
      return result
    }

    fun remember(podcast: DiscoveredPodcast) {
      metadata.update { previous ->
        val feedUrl = podcast.feedUrl?.trim()?.takeIf { it.isNotEmpty() } ?: previous?.feedUrl
        val description = podcast.description?.takeIf { it.isNotBlank() } ?: previous?.description
        // Catalog rows already carry normalized metadata in the common case.
        if (feedUrl == podcast.feedUrl && description == podcast.description) {
          podcast
        } else {
          podcast.copy(feedUrl = feedUrl, description = description)
        }
      }
      if (observation.isInitialized()) {
        publishMetadata()
      }
    }

    private fun publishMetadata() {
      val podcast = metadata.value ?: return
      val feedUrl = podcast.feedUrl
      val feed =
        if (podcast.description == null && feedUrl != null) {
          feeds.feed(feedUrl)
        } else {
          null
        }
      state.update { previous ->
        if (metadata.value != podcast) {
          previous
        } else {
          val cachedFeed = feed?.value as? FeedState.Success
          val description =
            if (cachedFeed != null) {
              HtmlDescription.plainText(cachedFeed.feed.description)
            } else {
              podcast.description
                ?: (previous as? State.Success)
                  ?.podcasts
                  ?.firstOrNull { it.feedUrl == podcast.feedUrl }
                  ?.description
            }
          podcast.withDescription(description)
        }
      }
    }

    private fun DiscoveredPodcast.withDescription(description: String?): State.Success {
      val published = if (this.description == description) this else copy(description = description)
      return State.Success(listOf(published))
    }

    private suspend fun loadMetadata() {
      state.update { if (it is State.Success) it else State.Loading }
      val result = load { service.lookup(id) }
      val podcast = (result as? State.Success)?.podcasts?.firstOrNull { it.id == id }
      if (podcast != null) {
        remember(podcast)
      } else {
        state.update { if (it is State.Success) it else result }
      }
    }

    private suspend fun observeDescription() {
      metadata.collectLatest { podcast ->
        val feedUrl = podcast?.feedUrl
        if (podcast != null && podcast.description == null && feedUrl != null) {
          feeds.feed(feedUrl).filterIsInstance<FeedState.Success>().collect { result ->
            val description = HtmlDescription.plainText(result.feed.description)
            state.update { previous ->
              if (metadata.value == podcast) {
                podcast.withDescription(description)
              } else {
                previous
              }
            }
          }
        }
      }
    }
  }
}
