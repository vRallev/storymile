package software.ralf.storymile.downloads

import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import software.ralf.app.platform.inject.metro.ContributesScoped
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.Scoped
import software.ralf.app.platform.scope.coroutine.launch
import software.ralf.storymile.database.EpisodeDownload
import software.ralf.storymile.database.EpisodeDownload.Origin
import software.ralf.storymile.database.EpisodeDownloadDatabase
import software.ralf.storymile.downloads.DownloadRepository.Download
import software.ralf.storymile.downloads.DownloadRepository.State
import software.ralf.storymile.downloads.DownloadRepository.Status
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.user.UserScope

/**
 * Serializes profile mutations and transfer callbacks. Only the workers run concurrently. Their
 * jobs identify individual attempts, so a late callback cannot affect a replacement transfer.
 */
@SingleIn(UserScope::class)
@ContributesScoped(UserScope::class)
class DownloadRepositoryImpl
internal constructor(
  private val database: EpisodeDownloadDatabase,
  private val files: EpisodeDownloadFiles,
  private val transfer: EpisodeTransfer,
  private val gate: DownloadGate,
  private val preferences: DownloadPreferences,
) : DownloadRepository, Scoped {
  override val state: StateFlow<State>
    field = MutableStateFlow(State())

  private val commands = Channel<suspend () -> Unit>(Channel.UNLIMITED)
  private val workers = mutableMapOf<Long, Job>()
  private val statuses = mutableMapOf<Long, Status>()
  private val removed = mutableSetOf<Long>()
  // Successful database emissions for other rows must not clear a failed deletion.
  private val failedRemovals = mutableSetOf<Long>()
  private var rows = emptyList<EpisodeDownload>()
  private var failure: DownloadFailure? = null

  override fun onEnterScope(scope: Scope) {
    scope.launch {
      // No request can write a file until orphan cleanup has finished.
      restore()
      launch { observeDownloads() }
      launch { observeQueue() }
      launch {
        // Reconsider waiting requests even when the database did not change.
        merge(gate.access, preferences.state).collect {
          submit {
            if (!canTransfer()) {
              pauseTransfers()
            }
          }
        }
      }
      publish()
      for (command in commands) {
        try {
          command()
        } catch (exception: CancellationException) {
          throw exception
        } catch (_: Exception) {
          currentCoroutineContext().ensureActive()
          failure = DownloadFailure.STORAGE
        }
        publish()
      }
    }
  }

  override fun onExitScope() {
    commands.cancel()
  }

  override suspend fun openAudio(episode: EpisodeKey): DownloadedAudio? {
    // Give startup recovery a chance to find a local file before the player starts an HTTP request.
    val snapshot = state.first { !it.isLoading || it.failure != null }
    val request = snapshot.downloads.find { it.episode.episodeKey == episode } ?: return null
    val complete = request.status as? Status.Complete ?: return null
    val size =
      try {
        files.publishedSize(request.id)
      } catch (exception: CancellationException) {
        throw exception
      } catch (_: Exception) {
        return null
      }
    if (size != complete.byteCount) {
      return null
    }

    return object : DownloadedAudio {
      override val byteCount = complete.byteCount
      override val contentType =
        complete.contentType?.takeIf { it.startsWith("audio/") }
          ?: request.episode.episode.enclosure.type
          ?: complete.contentType

      override suspend fun read(offset: Long, maxBytes: Int): ByteArray? =
        files.read(downloadId = request.id, offset = offset, maxBytes = maxBytes)
    }
  }

  override fun download(episode: EpisodeSnapshot) {
    if (!enabled()) {
      return
    }
    submit {
      if (enabled()) {
        database.requestDownload(episode, Origin.MANUAL)
        failure = null
      }
    }
  }

  override fun clearQueueDownloadExclusions() {
    // Run after pending deletions. The queue observer schedules any missing downloads.
    submit { database.clearQueueDownloadExclusions() }
  }

  override fun retry(downloadId: Long) {
    if (!enabled()) {
      return
    }
    submit {
      val row = rows.find { it.downloadId == downloadId } ?: return@submit
      if (enabled() && status(row) is Status.Failed) {
        // A rename can succeed even when the subsequent database write fails.
        val size = files.publishedSize(downloadId)
        if (size != null && size > 0) {
          complete(id = downloadId, size = size, contentType = null)
        } else {
          database.resetDownload(downloadId)
          statuses[downloadId] = Status.Pending
        }
        if (statuses[downloadId] !is Status.Failed) {
          failedRemovals.remove(downloadId)
        }
        failure = null
      }
    }
  }

  override fun cancel(downloadId: Long) {
    submit {
      val row = rows.find { it.downloadId == downloadId }
      if (row != null && status(row) !is Status.Complete) {
        remove(setOf(downloadId))
      }
    }
  }

  override fun delete(downloadIds: Collection<Long>) {
    val ids = downloadIds.toSet()
    if (ids.isNotEmpty()) {
      submit { remove(ids) }
    }
  }

  private fun submit(command: suspend () -> Unit) {
    commands.trySend(command)
  }

  private fun enabled(): Boolean = gate.access.value == DownloadGate.Access.ENABLED

  /** Keep requests queued until the profile's network preference has loaded. */
  private fun canTransfer(): Boolean {
    val policy = preferences.state.value
    return enabled() && policy.isLoaded && policy.canTransfer
  }

  private suspend fun restore() {
    while (true) {
      try {
        rows = database.downloads.first()
        val recovery = files.reconcile(rows.associate { it.downloadId to it.byteCount })
        for ((id, size) in recovery.published) {
          complete(id = id, size = size, contentType = null)
        }
        for (id in recovery.missing) {
          statuses[id] = Status.Failed(DownloadFailure.STORAGE)
        }
        return
      } catch (exception: CancellationException) {
        throw exception
      } catch (_: Exception) {
        state.value = State(failure = DownloadFailure.STORAGE)
        delay(5_000)
      }
    }
  }

  /** A locked gate pauses scheduling without changing the choice or deleting pending requests. */
  private suspend fun observeQueue() {
    combine(gate.access, preferences.state) { access, policy ->
        when {
          !policy.isLoaded -> QueueMode.PAUSED
          !policy.automaticQueue -> QueueMode.DISABLED
          access == DownloadGate.Access.ENABLED -> QueueMode.ENABLED
          else -> QueueMode.PAUSED
        }
      }
      .distinctUntilChanged()
      .collectLatest { mode ->
        when (mode) {
          QueueMode.PAUSED -> Unit
          QueueMode.DISABLED -> submit { cancelQueueDownloads() }
          QueueMode.ENABLED ->
            database.queueNeedsDownloads
              .onEach { needed ->
                if (needed && enabled() && preferences.state.value.automaticQueue) {
                  database.requestQueueDownloads()
                }
              }
              .retryWhen { cause, _ -> retryObservation(cause) }
              .collect()
        }
      }
  }

  private suspend fun cancelQueueDownloads() {
    if (preferences.state.value.automaticQueue) {
      return
    }
    // A worker may already have published its file. Finish recording it before cleanup.
    val active = rows.filter { it.origin == Origin.AUTOMATIC && it.downloadId in workers }
    pauseTransfers(active.mapTo(mutableSetOf()) { it.downloadId })
    database.cancelPendingQueueDownloads()
  }

  /** Retry storage operations without spinning while a volume is unavailable or full. */
  private suspend fun retryObservation(cause: Throwable): Boolean {
    if (cause !is Exception || cause is CancellationException) {
      return false
    }
    submit { failure = DownloadFailure.STORAGE }
    delay(5_000)
    return true
  }

  /** Keep refreshed feed details and manual promotions without losing in-flight progress. */
  private suspend fun observeDownloads() {
    database.downloads
      .retryWhen { cause, _ -> retryObservation(cause) }
      .collect { latest ->
        submit {
          val ids = latest.mapTo(mutableSetOf()) { it.downloadId }
          failure = null
          releaseDepartedDownloads(ids)
          // A queued observation can predate a remove command. Never restart a deleted request.
          removed.retainAll(ids)
          failedRemovals.retainAll(ids)
          rows = latest.filterNot { it.downloadId in removed }
          for (row in rows) {
            if (row.byteCount != null && statuses[row.downloadId] is Status.Complete) {
              statuses.remove(row.downloadId)
            }
          }
        }
      }
  }

  /** Queue removals commit metadata first. Startup reconciliation covers process death. */
  private suspend fun releaseDepartedDownloads(retained: Set<Long>) {
    val departed =
      rows.mapNotNullTo(mutableSetOf()) { row ->
        row.downloadId.takeUnless { it in retained }
      }
    if (departed.isEmpty()) {
      return
    }
    // A replacement request has a different ID. Stop only the writers for the old files.
    stopWorkers(departed)
    for (id in departed) {
      statuses.remove(id)
      try {
        files.delete(id)
      } catch (exception: CancellationException) {
        throw exception
      } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        failure = DownloadFailure.STORAGE
      }
    }
  }

  /** Invalidate queued callbacks and cancel all selected workers before waiting for their files. */
  private suspend fun stopWorkers(ids: Set<Long>) {
    val stopped = ids.mapNotNull { workers.remove(it) }
    for (job in stopped) {
      job.cancel()
    }
    stopped.joinAll()
  }

  /** Preserve saved audio and pending requests when access or the connection changes. */
  private suspend fun pauseTransfers(ids: Set<Long> = workers.keys.toSet()) {
    stopWorkers(ids)
    for (id in ids) {
      try {
        // Publication may have won the race with cancellation. Never discard a finished file.
        val size = files.publishedSize(id)
        if (size != null && size > 0) {
          complete(id = id, size = size, contentType = null)
        } else {
          files.discardPartial(id)
          statuses[id] = Status.Pending
        }
      } catch (exception: CancellationException) {
        throw exception
      } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        statuses[id] = Status.Failed(DownloadFailure.STORAGE)
      }
    }
  }

  /** Process the whole selection in one command so pending deletions never take a free slot. */
  private suspend fun remove(ids: Set<Long>) {
    stopWorkers(ids)
    for (row in rows) {
      val id = row.downloadId
      if (id !in ids) {
        continue
      }
      try {
        files.delete(id)
        database.removeDownload(id)
        removed += id
        failedRemovals.remove(id)
        statuses.remove(id)
      } catch (exception: CancellationException) {
        throw exception
      } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        // Keep this request retryable while the other files still free space.
        statuses[id] = Status.Failed(DownloadFailure.STORAGE)
        failedRemovals += id
      }
    }
    rows = rows.filterNot { it.downloadId in removed }
    failure = null
  }

  private fun status(row: EpisodeDownload): Status =
    statuses[row.downloadId]
      ?: row.byteCount?.let { Status.Complete(it, row.contentType) }
      ?: row.failure?.let { Status.Failed(DownloadFailure.valueOf(it.name)) }
      ?: Status.Pending

  private fun requested(row: EpisodeDownload): Boolean =
    row.origin == Origin.MANUAL || preferences.state.value.automaticQueue

  /** Start older manual requests first, then fill free slots with automatic requests. */
  private fun CoroutineScope.publish() {
    if (canTransfer() && workers.size < MAX_TRANSFERS) {
      rows
        .asReversed()
        .filter { requested(it) && status(it) == Status.Pending }
        .sortedBy { it.origin == Origin.AUTOMATIC }
        .take(MAX_TRANSFERS - workers.size)
        .forEach { start(it) }
    }
    val downloads = rows.map { row ->
      Download(
        id = row.downloadId,
        episode = row.snapshot,
        automatic = row.origin == Origin.AUTOMATIC,
        status = status(row),
      )
    }
    val policy = preferences.state.value
    state.value =
      State(
        downloads = downloads,
        isLoading = false,
        failure = if (failedRemovals.isEmpty()) failure else DownloadFailure.STORAGE,
        waitingForWifi =
          enabled() &&
            policy.isLoaded &&
            policy.wifiOnly &&
            !policy.canTransfer &&
            downloads.any { it.status == Status.Pending },
      )
  }

  private fun CoroutineScope.start(row: EpisodeDownload) {
    val id = row.downloadId
    statuses[id] = Status.Downloading(bytes = 0, total = null)
    workers[id] = launch {
      val attempt = coroutineContext.job
      // The route or access can change between scheduling this worker and running it.
      if (!canTransfer() || !requested(row)) {
        submit {
          if (workers[id] === attempt) {
            workers.remove(id)
            statuses[id] = Status.Pending
          }
        }
        return@launch
      }
      val result =
        try {
          transfer.download(id, row.sourceUrl) { bytes, total ->
            submit {
              if (workers[id] === attempt) {
                statuses[id] = Status.Downloading(bytes = bytes, total = total)
              }
            }
          }
        } catch (_: CancellationException) {
          // A cancelled transport can leave the owning worker alive. Release its slot.
          currentCoroutineContext().ensureActive()
          EpisodeTransfer.Result.Failed(DownloadFailure.NETWORK)
        }
      submit {
        if (workers[id] === attempt) {
          workers.remove(id)
          when (result) {
            is EpisodeTransfer.Result.Complete ->
              complete(id = id, size = result.byteCount, contentType = result.contentType)
            is EpisodeTransfer.Result.Failed -> {
              // Connectivity and transport callbacks can reach the command queue in either order.
              if (result.reason == DownloadFailure.NETWORK && !canTransfer()) {
                statuses[id] = Status.Pending
              } else {
                fail(id, result.reason)
              }
            }
          }
        }
      }
    }
  }

  private suspend fun fail(id: Long, reason: DownloadFailure) {
    val failed = mutableListOf(id)
    if (reason == DownloadFailure.INSUFFICIENT_STORAGE) {
      // Avoid opening one HTTP response per queued request on a full volume.
      for (pending in rows) {
        if (status(pending) == Status.Pending) {
          failed += pending.downloadId
        }
      }
    }
    // Stop all affected requests in memory first. The database itself can be out of space.
    for (downloadId in failed) {
      statuses[downloadId] = Status.Failed(reason)
    }
    val failure =
      when (reason) {
        DownloadFailure.NETWORK -> return
        DownloadFailure.INVALID_RESPONSE -> EpisodeDownload.Failure.INVALID_RESPONSE
        DownloadFailure.INSUFFICIENT_STORAGE -> EpisodeDownload.Failure.INSUFFICIENT_STORAGE
        DownloadFailure.STORAGE -> EpisodeDownload.Failure.STORAGE
      }
    for (downloadId in failed) {
      database.failDownload(downloadId, failure)
    }
  }

  private suspend fun complete(id: Long, size: Long, contentType: String?) {
    // One failed write during recovery must not prevent deletion to free space.
    statuses[id] =
      try {
        database.completeDownload(downloadId = id, byteCount = size, contentType = contentType)
        Status.Complete(size, contentType)
      } catch (exception: CancellationException) {
        throw exception
      } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        Status.Failed(DownloadFailure.STORAGE)
      }
  }

  private enum class QueueMode {
    PAUSED,
    DISABLED,
    ENABLED,
  }

  private companion object {
    const val MAX_TRANSFERS = 2
  }
}
