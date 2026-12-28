package software.ralf.storymile.notifications

import android.app.Notification
import software.ralf.storymile.deeplinks.DeepLink

/** Feature content for one call to [Notifications.prepare]. */
class NotificationModel(
  /** Reuse this ID when updating the same notification. */
  val id: NotificationId,
  /** Channel whose system settings control this notification. */
  val channel: Channel,
  /** Destination to open on tap. Null uses the ordinary launcher intent. */
  val deepLink: DeepLink? = null,
  /**
   * Sets the small icon, content and behavior. Tapping opens the app unless this block supplies
   * another content intent.
   */
  val configure: Notification.Builder.() -> Unit,
) {
  /** Android retains the user's settings when the localized name changes. */
  data class Channel(
    /** Stable identifier independent of the device language. */
    val id: String,
    /** Localized name shown in the system notification settings. */
    val name: String,
    /** Initial importance, such as [android.app.NotificationManager.IMPORTANCE_LOW]. */
    val importance: Int,
  )
}
