package software.ralf.storymile.workers

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import software.ralf.app.platform.scope.di.metro.metroDependencyGraph
import software.ralf.storymile.util.ReadyRootScopeProvider

/** WorkManager can start the process before an activity exists. Wait for the active user graph. */
class AndroidWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
  override suspend fun doWork(): Result {
    val work = workId(inputData) ?: return Result.failure()
    val outcome =
      dispatcher().run(work) { scope, worker ->
        WorkerNotifications.find(scope, work)?.run(this, worker) ?: worker.run()
      }
    return when (outcome) {
      Worker.Result.SUCCESS -> Result.success()
      Worker.Result.RETRY -> Result.retry()
      Worker.Result.FAILURE -> Result.failure()
    }
  }

  /** WorkManager calls this before expedited work on Android 11 and earlier. */
  override suspend fun getForegroundInfo(): ForegroundInfo {
    val work = checkNotNull(workId(inputData))
    val initial =
      dispatcher().withOwner<ForegroundInfo?>(work, null) { scope ->
        WorkerNotifications.find(scope, work)?.initial()
      }
    // The profile may have been deleted between scheduling and this callback.
    return checkNotNull(initial) { "The foreground worker is no longer registered." }
  }

  private suspend fun dispatcher(): WorkerDispatcher {
    val root = (applicationContext as ReadyRootScopeProvider).awaitRootScope()
    return root.metroDependencyGraph<WorkerDispatcher.Graph>().workerDispatcher
  }

  internal companion object {
    private const val KEY = "key"
    private const val OWNER = "owner"

    /**
     * An explicit empty owner identifies app work. Missing data must never select the app scope.
     */
    fun input(id: WorkId): Data = workDataOf(KEY to id.key.value, OWNER to id.storageId.orEmpty())

    fun workId(input: Data): WorkId? {
      val key = input.getString(KEY)?.takeIf { it.isNotBlank() } ?: return null
      val owner = input.getString(OWNER) ?: return null
      return WorkId(WorkKey(key), owner.ifEmpty { null })
    }
  }
}
