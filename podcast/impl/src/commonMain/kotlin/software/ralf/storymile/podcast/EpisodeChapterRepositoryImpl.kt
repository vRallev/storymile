package software.ralf.storymile.podcast

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import okio.ByteString.Companion.encodeUtf8
import software.ralf.storymile.http.HttpClient
import software.ralf.storymile.http.HttpResponse
import software.ralf.storymile.storage.Storage
import software.ralf.storymile.user.UserScope

/** Keeps one shared chapter load alive while the selected episode has observers. */
@Inject
@SingleIn(UserScope::class)
@ContributesBinding(UserScope::class)
class EpisodeChapterRepositoryImpl(
  private val client: HttpClient,
  @ForScope(UserScope::class) storage: Storage,
  @ForScope(UserScope::class) coroutineScope: CoroutineScope,
) : EpisodeChapterRepository {
  private val cache by lazy { storage.cache.directory("episode-chapters") }
  private val selected = MutableStateFlow<Selection?>(null)

  init {
    coroutineScope.launch {
      selected.collectLatest { selection ->
        val episode = selection?.entry?.episode ?: return@collectLatest
        if (episode.chapters.isNotEmpty()) {
          return@collectLatest
        }
        val url = episode.chaptersUrl
        if (url == null) {
          // Parse only the selected episode, including episodes queued before chapter support.
          selection.state.value =
            optional { DescriptionChapterParser.decode(episode.description) }.orEmpty()
          return@collectLatest
        }
        selection.state.subscriptionCount
          .map { it > 0 }
          .distinctUntilChanged()
          .collectLatest { observed ->
            if (observed) {
              load(selection, url)
            }
          }
      }
    }
  }

  override fun chapters(episode: EpisodeSnapshot): StateFlow<List<EpisodeChapter>> {
    // A late result for a previous selection can only reach its own flow.
    val selection = selected.updateAndGet { if (it?.entry == episode) it else Selection(episode) }
    return checkNotNull(selection).state
  }

  private suspend fun load(selection: Selection, url: String) {
    // A new URL for an existing episode must not reuse the old chapter timeline.
    val key = "${url.length}:$url${selection.entry.episodeKey.encode()}".encodeUtf8().sha256().hex()
    val state = selection.state
    var cached: List<EpisodeChapter>? = null
    if (state.value.isEmpty()) {
      cached = optional {
        cache.read(key)?.let { Json.decodeFromString<List<EpisodeChapter>>(it.decodeToString()) }
      }
      if (cached != null) {
        state.value = cached
      }
    }

    // Publishers can edit a chapter file in place. Keep cached markers if refresh fails.
    val response = optional {
      followRssRedirects(url) { destination ->
        client.get(destination) { JsonChapterParser.decode(body = it, url = destination) }
      }
    }
    // Only a successful cache read proves these chapters are on disk. Retry failed writes.
    if (response is HttpResponse.Success && response.data != cached) {
      state.value = response.data
      val _ = optional { cache.write(key, Json.encodeToString(response.data).encodeToByteArray()) }
    }
  }

  /** A chapter failure must not interrupt playback or prevent the next selection. */
  private suspend inline fun <T> optional(block: () -> T): T? =
    try {
      block()
    } catch (_: Exception) {
      currentCoroutineContext().ensureActive()
      null
    }

  private class Selection(val entry: EpisodeSnapshot) {
    val state = MutableStateFlow(entry.episode.chapters)
  }
}
