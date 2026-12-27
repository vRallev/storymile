package software.ralf.storymile.notifications

import android.app.Notification

/** Ready to post through [Notifications.show] or supply to an Android foreground service. */
class PreparedNotification(
  /** Use the same ID for foreground promotion and subsequent updates. */
  val id: NotificationId,
  /** The native notification with its channel and tap action configured. */
  val notification: Notification,
)
