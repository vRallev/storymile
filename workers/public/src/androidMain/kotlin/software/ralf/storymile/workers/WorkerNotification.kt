package software.ralf.storymile.workers

import kotlinx.coroutines.flow.Flow
import software.ralf.storymile.notifications.PreparedNotification

/**
 * Optional foreground notification for an Android [Worker]. Contribute it with the same Metro scope
 * qualifier and string key as the worker. Use one stable notification ID for [initial] and all
 * [updates], unique to the work and its owner.
 */
interface WorkerNotification {
  /** The Android foreground service type declared for this work in the feature manifest. */
  val foregroundServiceType: Int

  /** Emit progress while the worker runs, even when notification permission is missing. */
  val updates: Flow<PreparedNotification>

  /** Before Android 12, WorkManager needs this notification before expedited work starts. */
  fun initial(): PreparedNotification
}
