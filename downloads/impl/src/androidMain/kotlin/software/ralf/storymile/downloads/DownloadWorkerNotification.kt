package software.ralf.storymile.downloads

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.os.Build
import android.text.TextUtils
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.StringKey
import dev.zacsweers.metro.binding
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import software.ralf.storymile.coil.loadPodcastArtworkBitmap
import software.ralf.storymile.deeplinks.DeepLink
import software.ralf.storymile.downloads.impl.R
import software.ralf.storymile.notifications.NotificationId
import software.ralf.storymile.notifications.NotificationModel
import software.ralf.storymile.notifications.Notifications
import software.ralf.storymile.notifications.PreparedNotification
import software.ralf.storymile.user.UserScope
import software.ralf.storymile.user.UserSession
import software.ralf.storymile.workers.WorkerNotification

/** Provide localized download progress for foreground work and ordinary notifications. */
@Inject
@ContributesIntoMap(
  UserScope::class,
  binding = binding<@ForScope(UserScope::class) WorkerNotification>(),
)
@StringKey(DownloadWorker.KEY)
class DownloadWorkerNotification(
  session: UserSession,
  downloads: DownloadWorkState,
  private val application: Application,
  private val notifications: Notifications,
) : WorkerNotification {
  private val id = NotificationId(100_000 + session.storageId.toInt())
  private val progress = downloads.state.map { it?.progress }.distinctUntilChanged()

  // Publish text immediately. Changing percentages must not restart an in-flight cover request.
  private val artwork =
    progress
      .map { it?.artworkUrl }
      .distinctUntilChanged()
      .mapLatest { url ->
        if (url == null) {
          null
        } else {
          loadPodcastArtworkBitmap(context = application, artworkUrl = url)?.let { url to it }
        }
      }
      .onStart { emit(null) }

  override val foregroundServiceType: Int =
    if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0

  override val updates: Flow<Lazy<PreparedNotification>> =
    progress
      .combine(artwork) { current, cover ->
        // The previous cover may still be present while the next episode starts.
        current?.let { progress ->
          val bitmap = cover?.takeIf { it.first == progress.artworkUrl }?.second
          lazy { prepare(progress = progress, artwork = bitmap) }
        }
      }
      .filterNotNull()

  /** Expedited work may require a notification before the first byte or permission grant. */
  override fun initial(): PreparedNotification = prepare(progress = null)

  /** Choose the plural form separately for each count in the summary. */
  private fun quantity(resource: Int, count: Int): String =
    application.resources.getQuantityString(resource, count, count)

  /** A progress bar can replace the collapsed body. Keep the active and queued counts visible. */
  private fun Notification.Builder.showBatch(batch: DownloadProgress.Batch) {
    val running = quantity(resource = R.plurals.download_active_count, count = batch.active.size)
    val waiting = quantity(resource = R.plurals.download_queued_count, count = batch.queuedCount)
    setContentText(application.getString(R.string.download_summary, running, waiting))
    val inbox = Notification.InboxStyle()
    val line = application.getText(R.string.download_line)
    for (transfer in batch.active) {
      val label =
        transfer.percent?.let { application.getString(R.string.download_percent, it) }
          ?: application.getString(R.string.download_active)
      inbox.addLine(TextUtils.expandTemplate(line, label, transfer.title))
    }
    val queued = application.getString(R.string.download_queued)
    for (title in batch.queuedTitles) {
      inbox.addLine(TextUtils.expandTemplate(line, queued, title))
    }
    val hidden = batch.queuedCount - batch.queuedTitles.size
    if (hidden > 0) {
      inbox.addLine(quantity(resource = R.plurals.download_more, count = hidden))
    }
    setStyle(inbox)
  }

  /** Keep the received size visible even when the server omits the total length. */
  private fun Notification.Builder.showEpisode(single: DownloadProgress.Single) {
    val episode = single.episode
    val details =
      if (single.percent == null) {
        application.getString(
          R.string.download_unknown_size,
          episode.podcastTitle,
          single.downloaded,
        )
      } else {
        application.getString(
          R.string.download_details,
          episode.podcastTitle,
          single.percent,
          single.downloaded,
          single.total,
        )
      }
    setContentText(episode.episode.title)
    setProgress(100, single.percent ?: 0, single.percent == null)
    setStyle(Notification.BigTextStyle().setBigContentTitle(episode.episode.title).bigText(details))
  }

  private fun prepare(progress: DownloadProgress?, artwork: Bitmap? = null): PreparedNotification {
    val title =
      if (progress == null) {
        application.getString(R.string.download_starting)
      } else {
        quantity(resource = R.plurals.download_progress, count = progress.count)
      }
    val channel =
      NotificationModel.Channel(
        id = "episode_downloads",
        name = application.getString(R.string.download_channel),
        importance = NotificationManager.IMPORTANCE_LOW,
      )
    return notifications.prepare(
      NotificationModel(id = id, channel = channel, deepLink = DeepLink.Downloads) {
        setContentTitle(title)
        setSmallIcon(android.R.drawable.stat_sys_download)
        setCategory(Notification.CATEGORY_PROGRESS)
        if (Build.VERSION.SDK_INT >= 31) {
          // Short downloads can finish before Android shows a deferred notification.
          setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }
        setOnlyAlertOnce(true)
        setOngoing(true)
        setShowWhen(false)
        artwork?.let { setLargeIcon(it) }
        when (progress) {
          null -> setProgress(100, 0, true)
          is DownloadProgress.Batch -> showBatch(progress)
          is DownloadProgress.Single -> showEpisode(progress)
        }
      },
    )
  }
}
