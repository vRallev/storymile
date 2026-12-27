package software.ralf.storymile.downloads

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.pm.ServiceInfo
import android.os.Build
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.StringKey
import dev.zacsweers.metro.binding
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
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

  override val foregroundServiceType: Int =
    if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0

  override val updates: Flow<PreparedNotification> =
    downloads.state.map { it?.progress }.distinctUntilChanged().filterNotNull().map { prepare(it) }

  /** Expedited work may require a notification before the first byte or permission grant. */
  override fun initial(): PreparedNotification = prepare(progress = null)

  private fun prepare(progress: DownloadWork.Progress?): PreparedNotification {
    val title =
      if (progress == null) {
        application.getString(R.string.download_starting)
      } else {
        application.resources.getQuantityString(
          R.plurals.download_progress,
          progress.count,
          progress.count,
        )
      }
    val channel =
      NotificationModel.Channel(
        id = "episode_downloads",
        name = application.getString(R.string.download_channel),
        importance = NotificationManager.IMPORTANCE_LOW,
      )
    return notifications.prepare(
      NotificationModel(id = id, channel = channel) {
        setContentTitle(title)
        setSmallIcon(android.R.drawable.stat_sys_download)
        setCategory(Notification.CATEGORY_PROGRESS)
        setOnlyAlertOnce(true)
        setOngoing(true)
        setShowWhen(false)
        setProgress(100, progress?.percent ?: 0, progress?.percent == null)
      },
    )
  }
}
