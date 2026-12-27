package software.ralf.storymile.workers

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import software.ralf.storymile.util.Platform

/**
 * Desktop runs workers while the app is alive. iOS owns its transfers and Wasm has no downloads.
 */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class InProcessWorkBackend(
  private val platform: Platform,
  @ForScope(AppScope::class) private val app: CoroutineScope,
  private val dispatcher: Lazy<WorkerDispatcher>,
) : WorkBackend {
  private val mutex = Mutex()
  private val jobs = mutableMapOf<WorkId, Job>()

  override suspend fun schedule(id: WorkId, request: WorkRequest) {
    if (platform !is Platform.Desktop) return
    mutex.withLock {
      if (jobs[id]?.isActive == true) return
      jobs[id] = app.launch {
        while (dispatcher.value.run(id) == Worker.Result.RETRY) {
          delay(30.seconds)
        }
      }
    }
  }

  override suspend fun cancel(id: WorkId) {
    val job = mutex.withLock { jobs.remove(id) }
    job?.cancelAndJoin()
  }
}
