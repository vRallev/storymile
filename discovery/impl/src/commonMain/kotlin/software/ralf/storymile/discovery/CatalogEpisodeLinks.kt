package software.ralf.storymile.discovery

import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import software.ralf.storymile.http.HttpResponse
import software.ralf.storymile.util.mapStateFlow

/** Share one catalog request across episodes of the same show, including concurrent observers. */
internal class CatalogEpisodeLinks(
  private val service: PodcastDiscoveryService,
  private val scope: CoroutineScope,
  private val knownId: (String) -> String?,
) {
  private val recent = MutableStateFlow<List<Lookup>>(emptyList())

  /** Keep a small number of recent feeds. A later visit can pick up newly published episodes. */
  fun link(feedUrl: String, podcastTitle: String, guid: String): StateFlow<String?> {
    val lookups = recent.updateAndGet { previous ->
      val fresh = previous.filter { it.created.elapsedNow() < 15.minutes }
      val match =
        fresh.firstOrNull { it.feedUrl == feedUrl }
          ?: Lookup(feedUrl = feedUrl, title = podcastTitle)
      listOf(match) + fresh.filterNot { it === match }.take(7)
    }
    return lookups.first().pages.mapStateFlow { it[guid] }
  }

  private inner class Lookup(val feedUrl: String, private val title: String) {
    val created = TimeSource.Monotonic.markNow()

    // Create the flow only for the entry retained by the atomic cache update.
    val pages: StateFlow<Map<String, String>> by lazy {
      flow {
          val result = load()
          if (result == null) {
            // A transient failure should be retried on the next visit.
            recent.update { it - this@Lookup }
          } else {
            emit(result)
          }
        }
        .stateIn(scope = scope, started = SharingStarted.Lazily, initialValue = emptyMap())
    }

    /** Library snapshots can outlive Discovery's cache. A title alone never identifies a show. */
    private suspend fun load(): Map<String, String>? {
      return try {
        val id =
          knownId(feedUrl)
            ?: run {
              val results = service.search(title) as? HttpResponse.Success ?: return null
              results.data.firstOrNull { it.feedUrl == feedUrl }?.id ?: return emptyMap()
            }
        val response = service.episodeLinks(id = id, feedUrl = feedUrl)
        (response as? HttpResponse.Success)?.data
      } catch (exception: CancellationException) {
        throw exception
      } catch (_: Exception) {
        null
      }
    }
  }
}
