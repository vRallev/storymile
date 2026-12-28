package software.ralf.storymile.notifications

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import software.ralf.storymile.deeplinks.DeepLinkActions

/** Shares channels and the default tap action across features and profile changes. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class AndroidNotifications(private val application: Application) : Notifications {
  private val manager = checkNotNull(application.getSystemService(NotificationManager::class.java))
  private val channels = NotificationChannels { channel ->
    manager.createNotificationChannel(
      NotificationChannel(channel.id, channel.name, channel.importance),
    )
  }
  private val launcher by lazy {
    application.packageManager.getLaunchIntentForPackage(application.packageName)
  }

  override fun prepare(model: NotificationModel): PreparedNotification {
    channels.ensureRegistered(model.channel)
    val builder = Notification.Builder(application, model.channel.id)
    launcher?.let {
      // Copy the launcher so a destination never changes another notification's tap action.
      val intent = Intent(it).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
      model.deepLink?.let { destination -> intent.action = DeepLinkActions.encode(destination) }
      builder.setContentIntent(
        PendingIntent.getActivity(application, 0, intent, PendingIntent.FLAG_IMMUTABLE),
      )
    }
    return PreparedNotification(
      id = model.id,
      notification = builder.apply(model.configure).build(),
    )
  }

  override fun show(notification: PreparedNotification) {
    if (
      Build.VERSION.SDK_INT >= 33 &&
        application.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
          PackageManager.PERMISSION_GRANTED
    ) {
      return
    }
    if (manager.areNotificationsEnabled()) {
      try {
        manager.notify(notification.id.value, notification.notification)
      } catch (_: SecurityException) {
        // Permission can change between the check and the system call.
      }
    }
  }

  override fun dismiss(id: NotificationId) {
    manager.cancel(id.value)
  }
}
