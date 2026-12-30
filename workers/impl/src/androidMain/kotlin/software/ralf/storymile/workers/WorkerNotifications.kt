package software.ralf.storymile.workers

import android.os.Build
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Multibinds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.di.metro.metroDependencyGraph
import software.ralf.storymile.notifications.Notifications
import software.ralf.storymile.notifications.PreparedNotification
import software.ralf.storymile.permissions.Permission
import software.ralf.storymile.permissions.PermissionRepository
import software.ralf.storymile.permissions.PermissionState
import software.ralf.storymile.user.UserScope

/** Connects one worker's notification to WorkManager for the lifetime of one attempt. */
class WorkerNotifications
private constructor(
  private val content: WorkerNotification,
  private val notifications: Notifications,
  private val permissions: PermissionRepository,
) {
  /** WorkManager asks for this before it starts expedited work on Android 11 and earlier. */
  internal fun initial(): ForegroundInfo = content.initial().foregroundInfo()

  /** Stop observing progress as soon as the worker completes or its owner leaves the scope. */
  internal suspend fun run(host: CoroutineWorker, worker: Worker): Worker.Result = coroutineScope {
    val progress = launch {
      publish(
        updates = content.updates,
        grants = permissions.state(Permission.NOTIFICATIONS),
        promote = { host.promote(it) },
        show = { notifications.show(it) },
        dismiss = { notifications.dismiss(it.id) },
      )
    }
    try {
      worker.run()
    } finally {
      progress.cancel()
    }
  }

  /** Visibility may change before promotion. Keep regular work running on a restricted start. */
  private suspend fun CoroutineWorker.promote(update: PreparedNotification): Boolean {
    if (!canStartForegroundService()) {
      return false
    }
    return try {
      setForeground(update.foregroundInfo())
      true
    } catch (_: IllegalStateException) {
      currentCoroutineContext().ensureActive()
      false
    } catch (_: SecurityException) {
      false
    }
  }

  private suspend fun canStartForegroundService(): Boolean {
    if (Build.VERSION.SDK_INT < 31) {
      return true
    }
    return withContext(Dispatchers.Main.immediate) {
      ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
    }
  }

  private fun PreparedNotification.foregroundInfo(): ForegroundInfo =
    if (Build.VERSION.SDK_INT >= 29) {
      ForegroundInfo(id.value, notification, content.foregroundServiceType)
    } else {
      ForegroundInfo(id.value, notification)
    }

  companion object {
    /** Before Android 12, only workers with an initial notification can run expedited. */
    internal fun isAvailable(scope: Scope, id: WorkId): Boolean =
      id.key.value in bindings(scope, id)

    /** Resolve content in the same owner as the worker, even when two scopes use the same key. */
    internal fun find(scope: Scope, id: WorkId): WorkerNotifications? {
      val content = bindings(scope, id)[id.key.value] ?: return null
      val app = scope.metroDependencyGraph<AppGraph>()
      return WorkerNotifications(content, app.workerNotifications, app.workerPermissions)
    }

    private fun bindings(scope: Scope, id: WorkId): Map<String, WorkerNotification> =
      if (id.storageId == null) {
        scope.metroDependencyGraph<AppGraph>().appWorkerNotifications
      } else {
        scope.metroDependencyGraph<UserGraph>().userWorkerNotifications
      }

    /** Retry promotion on later updates. WorkManager takes over cleanup after promotion. */
    internal suspend fun <T : Any> publish(
      updates: Flow<Lazy<T>>,
      grants: Flow<PermissionState>,
      promote: suspend (T) -> Boolean,
      show: (T) -> Unit,
      dismiss: (T) -> Unit,
    ) {
      var foreground = false
      var ordinary: T? = null
      try {
        // A grant must republish the latest content even when progress hasn't changed.
        updates
          .combine(grants) { update, _ -> update }
          .conflate()
          .collect { pending ->
            val update = pending.value
            if (!foreground && promote(update)) {
              foreground = true
            } else {
              show(update)
              ordinary = update
            }
            // Coalesce bursts without holding up worker completion or cancellation.
            delay(1.seconds)
          }
      } finally {
        if (!foreground) {
          ordinary?.let { dismiss(it) }
        }
      }
    }
  }

  /** App-wide posting and permissions plus optional notifications for app-owned work. */
  @ContributesTo(AppScope::class)
  interface AppGraph {
    val workerNotifications: Notifications
    val workerPermissions: PermissionRepository

    @ForScope(AppScope::class)
    @Multibinds(allowEmpty = true)
    val appWorkerNotifications: Map<String, WorkerNotification>
  }

  /** Only resolve these bindings after the dispatcher has matched the active profile. */
  @ContributesTo(UserScope::class)
  interface UserGraph {
    @ForScope(UserScope::class)
    @Multibinds(allowEmpty = true)
    val userWorkerNotifications: Map<String, WorkerNotification>
  }
}
