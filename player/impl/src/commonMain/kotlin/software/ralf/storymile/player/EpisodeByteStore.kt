package software.ralf.storymile.player

import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import okio.ByteString.Companion.encodeUtf8
import software.ralf.storymile.http.HttpClient
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.storage.Storage
import software.ralf.storymile.user.UserScope

/** Opens independent playback readers over the active profile's episode cache. */
@SingleIn(UserScope::class)
class EpisodeByteStore
internal constructor(
  private val scope: CoroutineScope,
  private val http: HttpClient,
  private val cache: EpisodeChunkCache,
) {
  private var prefetchJob: Job? = null
  private var prefetchRequest: Pair<String, String>? = null

  @Inject
  constructor(
    @ForScope(UserScope::class) scope: CoroutineScope,
    http: HttpClient,
    @ForScope(UserScope::class) storage: Storage,
  ) : this(
    scope = scope,
    http = http,
    cache =
      EpisodeChunkCache(
        directory = storage.cache.directory("episodes-v1"),
        byteLimit = 512L * 1024 * 1024,
      ),
  )

  /**
   * Keeps only [cacheKey]. While paused, pass [prefetchSource] to download missing audio. Omit it
   * when playback takes over so the transport can read cached chunks and request its own ranges.
   */
  fun retainEpisode(cacheKey: String?, prefetchSource: String? = null) {
    val selection = cache.select(cacheKey)
    // Enqueue cleanup before the new source can read or write the cache.
    scope.launch(start = CoroutineStart.UNDISPATCHED) {
      try {
        cache.retain(selection)
      } catch (exception: CancellationException) {
        throw exception
      } catch (_: Exception) {
        // Playback can continue without disk cache if cleanup fails.
      }
    }

    val request =
      if (cacheKey != null && prefetchSource != null) cacheKey to prefetchSource else null
    if (prefetchRequest == request) {
      return
    }
    prefetchRequest = request
    prefetchJob?.cancel()
    prefetchJob = request?.let { (key, source) ->
      scope.launch {
        val bytes = reader(owner = this, source = source, cacheKey = key)
        try {
          bytes.prefetch()
        } catch (failure: CancellationException) {
          throw failure
        } catch (_: Exception) {
          // Play can retry an unavailable enclosure with any chunks already saved.
        } finally {
          bytes.close()
        }
      }
    }
  }

  fun open(source: String, cacheKey: String): EpisodeBytes =
    reader(owner = scope, source = source, cacheKey = cacheKey)

  private fun reader(owner: CoroutineScope, source: String, cacheKey: String): SharedEpisodeBytes =
    SharedEpisodeBytes(
      owner = owner,
      http = http,
      cache = cache.reader(cacheKey),
      source = source,
      sourceHash = source.encodeUtf8().sha256().hex(),
    )

  companion object {
    /** Matches the identity used by the queue and saved episode repositories. */
    fun cacheKey(feedUrl: String, episodeId: String): String =
      EpisodeKey(feedUrl = feedUrl, sourceEpisodeId = episodeId)
        .encode()
        .encodeUtf8()
        .sha256()
        .hex()
  }
}
