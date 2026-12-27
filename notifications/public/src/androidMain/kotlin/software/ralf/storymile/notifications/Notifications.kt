package software.ralf.storymile.notifications

/** Builds and posts Android notifications without prompting for permission. */
interface Notifications {
  /**
   * Registers the channel and builds a notification without posting it. Foreground services need
   * the result even when the user has denied notification permission.
   */
  fun prepare(model: NotificationModel): PreparedNotification

  /**
   * Posts or replaces an ordinary notification if Android allows it. Call again after a grant to
   * publish the current content. Suppressed notifications are not queued.
   */
  fun show(notification: PreparedNotification)

  /** Removes a notification posted with [show]. Foreground services handle removal separately. */
  fun dismiss(id: NotificationId)
}
