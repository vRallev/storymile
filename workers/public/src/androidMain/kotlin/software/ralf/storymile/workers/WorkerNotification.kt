package software.ralf.storymile.workers

import kotlinx.coroutines.flow.Flow
import software.ralf.storymile.notifications.PreparedNotification

/**
 * Optional foreground notification for an Android [Worker]. Contribute it with the same Metro scope
 * qualifier and string key as the worker. Use one stable notification ID for [initial] and all
 * [updates], unique to the work and its owner.
 */
interface WorkerNotification {
  /** The foreground service type declared on the worker service in the manifest. */
  val foregroundServiceType: Int

  /** Defer preparation until this update survives coalescing. A grant can reuse the same value. */
  val updates: Flow<Lazy<PreparedNotification>>

  /** Before Android 12, WorkManager needs this notification before expedited work starts. */
  fun initial(): PreparedNotification
}
