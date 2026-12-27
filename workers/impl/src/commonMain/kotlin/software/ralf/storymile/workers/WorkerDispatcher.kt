package software.ralf.storymile.workers

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Multibinds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import software.ralf.app.platform.scope.RootScopeProvider
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.coroutine.MainCoroutineDispatcher
import software.ralf.app.platform.scope.coroutine.coroutineScope
import software.ralf.app.platform.scope.di.metro.metroDependencyGraph
import software.ralf.storymile.user.UserManager
import software.ralf.storymile.user.UserScope
import software.ralf.storymile.util.runChildOperation

/** Resolve a scheduled key in the current graph each time the platform starts an attempt. */
@Inject
class WorkerDispatcher(
  private val roots: RootScopeProvider,
  private val users: UserManager,
  @MainCoroutineDispatcher private val main: CoroutineDispatcher,
) {
  /** Retire jobs for deleted profiles. A missing registration in a live graph is an error. */
  suspend fun run(
    id: WorkId,
    execute: suspend (Scope, Worker) -> Worker.Result = { _, worker -> worker.run() },
  ): Worker.Result =
    withOwner(id, Worker.Result.SUCCESS) { scope ->
      val workers =
        if (id.storageId == null) {
          scope.metroDependencyGraph<Graph>().appWorkers
        } else {
          scope.metroDependencyGraph<UserGraph>().userWorkers
        }
      val worker = workers[id.key.value] ?: return@withOwner Worker.Result.FAILURE
      execute(scope, worker)
    }

  /** Match the owner and attach to its lifetime on the same dispatcher as profile replacement. */
  suspend fun <T> withOwner(id: WorkId, missing: T, block: suspend (Scope) -> T): T {
    val caller = currentCoroutineContext().minusKey(Job)
    return withContext(main) {
      val session = if (id.storageId == null) null else users.userSession.value
      if (session?.storageId != id.storageId) return@withContext missing
      val scope = session?.scope ?: roots.rootScope
      if (scope.isDestroyed()) return@withContext missing

      // Preserve the platform dispatcher while linking cancellation to both jobs.
      val child = scope.coroutineScope()
      try {
        child.runChildOperation { withContext(caller) { block(scope) } }
      } finally {
        child.cancel()
      }
    }
  }

  /** Entry point for platform callbacks and workers owned by the app. */
  @ContributesTo(AppScope::class)
  interface Graph {
    val workerDispatcher: WorkerDispatcher

    @ForScope(AppScope::class) @Multibinds(allowEmpty = true) val appWorkers: Map<String, Worker>
  }

  /** User registrations can depend on the current profile's repositories. */
  @ContributesTo(UserScope::class)
  interface UserGraph {
    @ForScope(UserScope::class) @Multibinds(allowEmpty = true) val userWorkers: Map<String, Worker>
  }
}
