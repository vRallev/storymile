package software.ralf.storymile.mediacontrols

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.browse.MediaBrowser
import android.media.browse.MediaBrowser.MediaItem
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.service.media.MediaBrowserService
import android.view.KeyEvent
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNotNull
import assertk.assertions.isTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import software.ralf.app.platform.robot.Robot

/** Uses the same platform browser and session token as a legacy Android Auto client. */
class MediaBrowserRobot(private val application: Application) : Robot {
  private lateinit var queue: List<MediaItem>
  private lateinit var browser: MediaBrowser
  private lateinit var controller: MediaController

  /** Discover the exported service and subscribe before opening any activity. */
  fun connect() =
    runBlocking(Dispatchers.Main) {
      val intent = Intent(MediaBrowserService.SERVICE_INTERFACE).setPackage(application.packageName)
      val service = checkNotNull(application.packageManager.resolveService(intent, 0)).serviceInfo
      assertThat(service.exported).isTrue()
      val connected = CompletableDeferred<Unit>()
      val callback =
        object : MediaBrowser.ConnectionCallback() {
          override fun onConnected() {
            connected.complete(Unit)
          }

          override fun onConnectionFailed() {
            connected.completeExceptionally(
              IllegalStateException("Media browser connection failed"),
            )
          }
        }
      browser = MediaBrowser(application, ComponentName(application, service.name), callback, null)
      browser.connect()
      checkNotNull(withTimeoutOrNull(10_000) { connected.await() }) { "Connection timed out" }
      controller = MediaController(application, browser.sessionToken)
      val tabs = read(browser.root)
      assertThat(tabs.all { it.isBrowsable && !it.isPlayable }).isTrue()
      assertThat(tabs.map { it.mediaId }).isEqualTo(listOf("queue", "downloads", "shows", "saved"))
      tabs.forEach { tab ->
        val uri = checkNotNull(tab.description.iconUri)
        assertThat(uri.pathSegments.first()).isEqualTo("drawable")
        checkNotNull(application.contentResolver.openInputStream(uri)).close()
      }
    }

  /** Read the queue after the last bundled episode has been saved. */
  fun seeEpisode(title: String) {
    queue = runBlocking(Dispatchers.Main) { read("queue") }
    val episode = queue.single { it.description.title.toString() == title }
    assertThat(episode.isPlayable).isTrue()
    val uri = checkNotNull(episode.description.iconUri)
    val cover =
      application.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
    assertThat(cover).isNotNull()
  }

  fun play(title: String) {
    val item = queue.single { it.description.title.toString() == title }
    controller.transportControls.playFromMediaId(checkNotNull(item.mediaId), null)
  }

  fun playFromSearch(query: String) = controller.transportControls.playFromSearch(query, null)

  fun seePlaying(title: String) {
    assertThat(controller.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)).isEqualTo(title)
    assertThat(controller.playbackState?.state).isEqualTo(PlaybackState.STATE_PLAYING)
  }

  fun pause() = controller.transportControls.pause()

  fun seePausedAt(title: String, positionMillis: Long) {
    assertThat(controller.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)).isEqualTo(title)
    assertThat(controller.playbackState?.state).isEqualTo(PlaybackState.STATE_PAUSED)
    assertThat(controller.playbackState?.position).isEqualTo(positionMillis)
    val trackButtons = PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS
    assertThat(checkNotNull(controller.playbackState).actions and trackButtons)
      .isEqualTo(trackButtons)
  }

  fun pressNext() = press(KeyEvent.KEYCODE_MEDIA_NEXT)

  fun pressPrevious() = press(KeyEvent.KEYCODE_MEDIA_PREVIOUS)

  private fun press(keyCode: Int) {
    controller.dispatchMediaButtonEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
    controller.dispatchMediaButtonEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
  }

  fun stop() = controller.transportControls.stop()

  override fun close() {
    if (::browser.isInitialized) {
      runBlocking(Dispatchers.Main) { browser.disconnect() }
    }
  }

  private suspend fun read(parent: String): List<MediaItem> {
    val result = CompletableDeferred<List<MediaItem>>()
    browser.subscribe(
      parent,
      object : MediaBrowser.SubscriptionCallback() {
        override fun onChildrenLoaded(parentId: String, children: List<MediaItem>) {
          result.complete(children)
        }

        override fun onError(parentId: String) {
          result.completeExceptionally(IllegalStateException("Cannot browse $parentId"))
        }
      },
    )
    return checkNotNull(withTimeoutOrNull(10_000) { result.await() }) { "No result for $parent" }
  }
}
