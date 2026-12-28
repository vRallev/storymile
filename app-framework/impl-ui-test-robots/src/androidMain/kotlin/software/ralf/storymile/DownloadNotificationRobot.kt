package software.ralf.storymile

import software.ralf.app.platform.inject.robot.ContributesRobot
import software.ralf.app.platform.robot.Robot
import software.ralf.storymile.downloads.DownloadWorkerNotification
import software.ralf.storymile.user.UserScope

/** Exercises the real notification action without waiting for a transfer or opening System UI. */
@ContributesRobot(UserScope::class)
class DownloadNotificationRobot(notification: DownloadWorkerNotification) : Robot {
  private val contentIntent = checkNotNull(notification.initial().notification.contentIntent)

  /** Sends the same pending intent on each tap, as Android does for an ongoing notification. */
  fun tap() {
    contentIntent.send()
  }
}
