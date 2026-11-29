package software.ralf.storymile.player

import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import okio.ByteString.Companion.encodeUtf8
import software.ralf.storymile.http.HttpClient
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
   * Keeps the selected episode's cached bytes, or clears playback cache when [cacheKey] is null.
   */
  fun retainEpisode(cacheKey: String?) {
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
  }

  fun open(source: String, cacheKey: String): EpisodeBytes =
    SharedEpisodeBytes(
      owner = scope,
      http = http,
      cache = cache.reader(cacheKey),
      source = source,
      sourceHash = source.encodeUtf8().sha256().hex(),
    )

  companion object {
    /** Matches the identity used by the queue and saved episode repositories. */
    fun cacheKey(feedUrl: String, episodeId: String): String =
      "${feedUrl.length}:$feedUrl$episodeId".encodeUtf8().sha256().hex()
  }
}
