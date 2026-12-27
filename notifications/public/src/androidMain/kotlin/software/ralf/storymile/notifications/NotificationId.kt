package software.ralf.storymile.notifications

import kotlin.jvm.JvmInline

/** Stable app-wide identity for updates and dismissal, including after a process restart. */
@JvmInline
value class NotificationId(
  /** A nonzero ID suitable for foreground services. */
  val value: Int,
) {
  init {
    require(value != 0) { "Foreground notifications require a nonzero ID." }
  }
}
