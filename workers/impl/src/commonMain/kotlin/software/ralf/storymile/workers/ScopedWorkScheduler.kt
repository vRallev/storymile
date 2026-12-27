package software.ralf.storymile.workers

import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import software.ralf.storymile.logging.Logger.Companion.logger

/** Serialize updates per key. A failed submission must not block cancellation or other keys. */
internal class ScopedWorkScheduler(
  private val storageId: String?,
  app: CoroutineScope,
  private val backend: WorkBackend,
) : WorkScheduler {
  private val changes = Channel<Change>(Channel.UNLIMITED)

  init {
    app.launch {
      val submissions = mutableMapOf<WorkId, Job>()
      for (change in changes) {
        val id = WorkId(change.key, storageId)
        submissions[id]?.cancelAndJoin()
        submissions[id] = launch { submit(id, change.request) }
      }
      // Profile teardown closes the channel. Platform cancellation must outlive that profile.
      for ((id, submission) in submissions) {
        submission.cancelAndJoin()
        launch { submit(id, null) }
      }
    }
  }

  override fun schedule(request: WorkRequest) {
    changes.trySend(Change(request.key, request))
  }

  override fun cancel(key: WorkKey) {
    changes.trySend(Change(key, null))
  }

  /** Reject late requests after the owning profile exits. */
  fun close() {
    changes.close()
  }

  private suspend fun submit(id: WorkId, request: WorkRequest?) {
    while (true) {
      try {
        if (request == null) backend.cancel(id) else backend.schedule(id, request)
        return
      } catch (exception: Exception) {
        currentCoroutineContext().ensureActive()
        logger.w(exception) { "Could not submit background work for ${id.key.value}" }
        delay(30.seconds)
      }
    }
  }

  private data class Change(val key: WorkKey, val request: WorkRequest?)
}
