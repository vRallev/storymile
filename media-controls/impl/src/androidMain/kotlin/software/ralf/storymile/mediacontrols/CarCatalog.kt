package software.ralf.storymile.mediacontrols

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import software.ralf.storymile.downloads.DownloadRepository
import software.ralf.storymile.media.controls.impl.R
import software.ralf.storymile.player.Player
import software.ralf.storymile.podcast.EpisodeProgressRepository
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.PodcastFeed
import software.ralf.storymile.podcast.QueueRepository
import software.ralf.storymile.podcast.SavedEpisodeRepository
import software.ralf.storymile.podcast.SavedShowRepository

/** The profile's browse tree. Android Auto draws the tabs, show grid and playable episode lists. */
@OptIn(UnstableApi::class)
internal class CarCatalog(
  private val context: Context,
  storageId: String,
  player: Player,
  queue: QueueRepository,
  downloads: DownloadRepository,
  shows: SavedShowRepository,
  saved: SavedEpisodeRepository,
  private val progress: EpisodeProgressRepository,
  private val artwork: (String?) -> Uri?,
) {
  private val library =
    CarLibrary(
      storageId = storageId,
      player = player.state,
      queue = queue.episodes,
      downloads = downloads.state,
      shows = shows.shows,
      saved = saved.episodes,
    )

  private val tabs =
    listOf(
      tab(id = QUEUE, label = R.string.car_queue, icon = R.drawable.ic_car_queue),
      tab(id = DOWNLOADS, label = R.string.car_downloads, icon = R.drawable.ic_car_downloads),
      tab(id = SHOWS, label = R.string.car_shows, icon = R.drawable.ic_car_shows),
      tab(id = SAVED, label = R.string.car_saved, icon = R.drawable.ic_car_saved),
    )

  private var displayedShows = emptyList<PodcastFeed>()

  /** Ask connected browsers to discard the previous profile, even when a folder is now empty. */
  fun invalidate(session: MediaLibrarySession) {
    tabs.forEach { session.notifyChildrenChanged(it.mediaId, 0, null) }
    displayedShows.forEach { session.notifyChildrenChanged(library.showId(it.feedUrl), 0, null) }
  }

  /** Publish the same metadata for a resumed episode and its entry in the browser. */
  fun selection(episode: EpisodeSnapshot): MediaItem = playable(listOf(episode)).single()

  /** Use the same ID in playback metadata as in the browser. */
  fun mediaId(episode: EpisodeSnapshot): String = library.mediaId(episode)

  /** A legacy play-from-search request can have an empty search string. */
  suspend fun resolve(request: MediaItem): EpisodeSnapshot? {
    val query = request.requestMetadata.searchQuery
    return if (query != null) {
      library.search(query).firstOrNull()
    } else {
      library.find(request.mediaId)
    }
  }

  suspend fun search(query: String): List<MediaItem> = playable(library.search(query))

  /** Media3 also looks up folders by ID when a browser subscribes. */
  suspend fun item(mediaId: String): MediaItem? =
    when (mediaId) {
      ROOT -> root()
      QUEUE,
      DOWNLOADS,
      SHOWS,
      SAVED -> tabs.first { it.mediaId == mediaId }
      else ->
        library.show(mediaId)?.let { show(it) } ?: library.find(mediaId)?.let { selection(it) }
    }

  suspend fun children(parentId: String): List<MediaItem> =
    when (parentId) {
      ROOT -> tabs
      QUEUE -> playable(library.queue.first())
      DOWNLOADS -> playable(library.downloaded.first())
      SHOWS -> library.shows.first().take(CarLibrary.LIMIT).map { show(it) }
      SAVED -> playable(library.saved.first())
      else -> {
        val feed = library.show(parentId)
        if (feed == null) {
          emptyList()
        } else {
          playable(feed.episodes.map { feed.snapshot(it) })
        }
      }
    }

  /** Keep subscriptions current while the user edits the library on another surface. */
  suspend fun observe(session: MediaLibrarySession): Unit = coroutineScope {
    fun changed(id: String) = session.notifyChildrenChanged(id, Int.MAX_VALUE, null)
    launch { library.queue.drop(1).collect { changed(QUEUE) } }
    launch { library.saved.drop(1).collect { changed(SAVED) } }
    launch {
      library.downloaded.collect {
        changed(DOWNLOADS)
        changed(QUEUE)
        changed(SAVED)
      }
    }
    launch {
      library.shows.collect { shows ->
        changed(SHOWS)
        // A folder can remain open after its show is unfollowed.
        displayedShows.forEach { changed(library.showId(it.feedUrl)) }
        displayedShows = shows.take(CarLibrary.LIMIT)
      }
    }
  }

  private fun tab(id: String, label: Int, icon: Int): MediaItem {
    val iconName = context.resources.getResourceEntryName(icon)
    val style =
      if (id == SHOWS) {
        MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM
      } else {
        MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM
      }
    return folder(
      id = id,
      title = context.getString(label),
      // Car hosts resolve the resource by type and entry name in the source package.
      uri = "android.resource://${context.packageName}/drawable/$iconName".toUri(),
      extras =
        Bundle().apply {
          putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, style)
          putInt(
            MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE,
            MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM,
          )
        },
    )
  }

  private fun show(feed: PodcastFeed): MediaItem =
    folder(id = library.showId(feed.feedUrl), title = feed.title, uri = artwork(feed.artworkUrl))

  private fun playable(episodes: List<EpisodeSnapshot>): List<MediaItem> {
    val downloaded = library.downloadedKeys()
    val positions = progress.queuedProgress.value
    return library.visible(episodes).map { snapshot ->
      val episode = snapshot.episode
      val duration = episode.duration?.inWholeMilliseconds
      val extras = Bundle()
      if (snapshot.episodeKey in downloaded) {
        extras.putLong(
          MediaConstants.EXTRAS_KEY_DOWNLOAD_STATUS,
          MediaConstants.EXTRAS_VALUE_STATUS_DOWNLOADED,
        )
      }
      positions?.get(snapshot.episodeKey)?.let {
        val key = MediaConstants.EXTRAS_KEY_COMPLETION_STATUS
        when {
          it.isCompleted ->
            extras.putInt(key, MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_FULLY_PLAYED)
          it.position.inWholeMilliseconds == 0L ->
            extras.putInt(key, MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_NOT_PLAYED)
          duration != null && duration > 0 -> {
            val fraction = it.position.inWholeMilliseconds.toDouble() / duration
            extras.putInt(key, MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_PARTIALLY_PLAYED)
            extras.putDouble(
              MediaConstants.EXTRAS_KEY_COMPLETION_PERCENTAGE,
              fraction.coerceIn(0.0, 1.0),
            )
          }
        }
      }
      val metadata =
        MediaMetadata.Builder()
          .setTitle(episode.title)
          .setArtist(snapshot.podcastTitle)
          .setSubtitle(snapshot.podcastTitle)
          .setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE)
          .setIsBrowsable(false)
          .setIsPlayable(true)
          .setDurationMs(duration)
          .setArtworkUri(artwork(snapshot.artworkUrl))
          .setExtras(extras)
          .build()
      MediaItem.Builder().setMediaId(mediaId(snapshot)).setMediaMetadata(metadata).build()
    }
  }

  companion object {
    const val ROOT = "root"
    private const val QUEUE = "queue"
    private const val DOWNLOADS = "downloads"
    private const val SHOWS = "shows"
    private const val SAVED = "saved"

    /** Legacy browsers can block the main thread while obtaining the root. Never wait for data. */
    fun root(): MediaItem = folder(id = ROOT, title = "Storymile")

    private fun folder(
      id: String,
      title: String,
      uri: Uri? = null,
      extras: Bundle? = null,
    ): MediaItem {
      val metadata =
        MediaMetadata.Builder()
          .setTitle(title)
          .setArtworkUri(uri)
          .setIsBrowsable(true)
          .setIsPlayable(false)
          .setExtras(extras)
          .build()
      return MediaItem.Builder().setMediaId(id).setMediaMetadata(metadata).build()
    }
  }
}
