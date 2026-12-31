package software.ralf.storymile.mediacontrols

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.ConnectionResult
import androidx.media3.session.MediaSession.ControllerInfo
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import androidx.media3.session.SessionError
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/** Bridges platform browser and voice requests to the profile that owns the phone player. */
@OptIn(UnstableApi::class)
internal class CarSessionCallback(
  private val scope: CoroutineScope,
  private val adapter: SessionPlayer,
) : MediaLibrarySession.Callback {
  private val clients = mutableSetOf<ControllerInfo>()
  val browsing: StateFlow<Boolean>
    field = MutableStateFlow(false)

  override fun onConnectAsync(
    session: MediaSession,
    controller: ControllerInfo,
  ): ListenableFuture<ConnectionResult> {
    // Keep private feeds and playback commands within the platform's media trust boundary.
    if (!controller.isTrusted) {
      return Futures.immediateFuture(ConnectionResult.reject())
    }
    return super.onConnectAsync(session, controller)
  }

  override fun onGetLibraryRoot(
    session: MediaLibrarySession,
    browser: ControllerInfo,
    params: LibraryParams?,
  ): ListenableFuture<LibraryResult<MediaItem>> {
    // Legacy browsers block the main thread for the root. Never wait for storage here.
    if (params?.isRecent != true) {
      clients.add(browser)
      browsing.value = true
    }
    return Futures.immediateFuture(LibraryResult.ofItem(CarCatalog.root(), params))
  }

  override fun onDisconnected(session: MediaSession, controller: ControllerInfo) {
    clients.remove(controller)
    browsing.value = clients.isNotEmpty()
  }

  override fun onGetItem(session: MediaLibrarySession, browser: ControllerInfo, mediaId: String) =
    browse { catalog ->
      catalog.item(mediaId)?.let { LibraryResult.ofItem(it, null) }
        ?: LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
    }

  override fun onGetChildren(
    session: MediaLibrarySession,
    browser: ControllerInfo,
    parentId: String,
    page: Int,
    pageSize: Int,
    params: LibraryParams?,
  ) = browse { catalog ->
    val children = catalog.children(parentId)
    val visible =
      if (parentId == CarCatalog.ROOT) {
        val limit = browser.connectionHints.getInt(MediaConstants.EXTRAS_KEY_ROOT_CHILDREN_LIMIT, 4)
        children.take(limit.coerceAtLeast(0))
      } else {
        children
      }
    LibraryResult.ofItemList(visible.page(index = page, size = pageSize), params)
  }

  override fun onSearch(
    session: MediaLibrarySession,
    browser: ControllerInfo,
    query: String,
    params: LibraryParams?,
  ) = scope.future {
    val count = readCatalog { it.search(query).size }
    // Legacy search waits for this callback even if the returned future reports an error.
    session.notifySearchResultChanged(browser, query, count ?: 0, params)
    if (count == null) {
      LibraryResult.ofError<Void>(SessionError.ERROR_IO)
    } else {
      LibraryResult.ofVoid(params)
    }
  }

  override fun onGetSearchResult(
    session: MediaLibrarySession,
    browser: ControllerInfo,
    query: String,
    page: Int,
    pageSize: Int,
    params: LibraryParams?,
  ) = browse { catalog ->
    LibraryResult.ofItemList(catalog.search(query).page(index = page, size = pageSize), params)
  }

  // Android Auto asks for a single list. Other Media3 browsers can request smaller pages.
  private fun List<MediaItem>.page(index: Int, size: Int): List<MediaItem> {
    val start = index.toLong() * size
    return if (start in 0L until this.size) drop(start.toInt()).take(size) else emptyList()
  }

  private fun <T : Any> browse(
    read: suspend (CarCatalog) -> LibraryResult<T>,
  ): ListenableFuture<LibraryResult<T>> = scope.future {
    readCatalog(read) ?: LibraryResult.ofError(SessionError.ERROR_IO)
  }

  private suspend fun <T : Any> readCatalog(read: suspend (CarCatalog) -> T): T? =
    withTimeoutOrNull(6.seconds) {
      val profile = adapter.profile.filterNotNull().first()
      val result = withContext(Dispatchers.Default) { read(profile.catalog) }
      result.takeIf { adapter.profile.value === profile }
    }

  override fun onSetMediaItems(
    mediaSession: MediaSession,
    controller: ControllerInfo,
    mediaItems: List<MediaItem>,
    startIndex: Int,
    startPositionMs: Long,
  ) = resolve(request = mediaItems.singleOrNull(), selection = adapter.beginSelection())

  override fun onPlaybackResumption(
    mediaSession: MediaSession,
    controller: ControllerInfo,
    isForPlayback: Boolean,
  ) =
    resolve(
      request =
        MediaItem.Builder()
          .setRequestMetadata(MediaItem.RequestMetadata.Builder().setSearchQuery("").build())
          .build(),
      selection = if (isForPlayback) adapter.beginSelection() else null,
      resume = true,
    )

  /** Resolve both legacy playFromMediaId and playFromSearch. Never accept a controller's URI. */
  private fun resolve(
    request: MediaItem?,
    selection: Long?,
    resume: Boolean = false,
  ): ListenableFuture<MediaItemsWithStartPosition> = scope.future {
    withTimeout(6.seconds) {
      val profile = adapter.profile.filterNotNull().first()
      val prepared = if (resume && selection != null) adapter.preparedEpisode() else null
      val episode =
        prepared
          ?: withContext(Dispatchers.Default) {
            profile.catalog.resolve(requireNotNull(request))
          }
      require(episode != null && adapter.profile.value === profile) { "Episode unavailable" }
      check(selection == null || adapter.isCurrent(selection)) { "Selection superseded" }
      // The in-process tag is delivered only to SessionPlayer. Media3 requires a URI for tags.
      val item =
        profile.catalog.selection(episode).buildUpon().setUri(Uri.EMPTY).setTag(episode).build()
      MediaItemsWithStartPosition(listOf(item), C.INDEX_UNSET, C.TIME_UNSET)
    }
  }
}
