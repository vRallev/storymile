package software.ralf.storymile.downloads

import dev.zacsweers.metro.SingleIn
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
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
import kotlinx.coroutines.flow.map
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
  private val clock: Clock,
) : DownloadRepository, Scoped {
  override val state: StateFlow<State>
    field = MutableStateFlow(State())

  private val commands = Channel<suspend () -> Unit>(Channel.UNLIMITED)
  private val workers = mutableMapOf<Long, Job>()
  // Room can emit an older snapshot after an attempt finishes. Only the command loop updates
  // the live status and retry budget until the download is complete or removed.
  private val attempts = mutableMapOf<Long, DownloadAttempt>()
  private val removed = mutableSetOf<Long>()
  // Successful database emissions for other rows must not clear a failed deletion.
  private val failedRemovals = mutableSetOf<Long>()
  private var rows = emptyList<EpisodeDownload>()
  private var failure: DownloadFailure? = null
  // Only cache capacity after a shortage. Transfers always check their actual remaining size.
  private var availableBytes = Long.MAX_VALUE

  override fun onEnterScope(scope: Scope) {
    scope.launch {
      // No request can write a file until orphan cleanup has finished.
      restore()
      launch { observeDownloads() }
      launch { observeQueue() }
      launch { observeRetries() }
      launch { observeStorage() }
      launch {
        // Reconsider waiting requests even when the database did not change.
        merge(gate.access, preferences.state).collect {
          submit {
            if (canTransfer()) {
              checkStorage()
            } else {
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
      if (!enabled()) {
        return@submit
      }
      val current = status(row)
      val attempt = attempts[downloadId]
      if (current == Status.Pending && attempt?.retry?.canRetryNow == true) {
        // The command loop starts eligible work after this mutation. Keep the request and budget.
        attempt.retry = null
      } else if (current is Status.Failed) {
        // A rename can succeed even when the subsequent database write fails.
        val size = files.publishedSize(downloadId)
        if (size != null && size > 0) {
          complete(id = downloadId, size = size, contentType = null)
        } else {
          if (current.reason != DownloadFailure.NETWORK) {
            database.resetDownload(downloadId)
          }
          // An exhausted request can still have a server-imposed delay.
          attempts[downloadId] = DownloadAttempt(retry = attempt?.retry)
        }
        if (status(row) !is Status.Failed) {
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
        val recovery =
          files.reconcile(
            expectedSizes = rows.associate { it.downloadId to it.byteCount },
            now = clock.now(),
          )
        for ((id, size) in recovery.published) {
          complete(id = id, size = size, contentType = null)
        }
        for (id in recovery.missing) {
          attempt(id).status = Status.Failed(DownloadFailure.STORAGE)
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

  /** Keep one cancellable timer for the earliest deadline. Only the command loop starts work. */
  private suspend fun observeRetries() {
    state
      .map { snapshot ->
        snapshot.downloads.mapNotNull { (it.status as? Status.Retrying)?.at }.minOrNull()
      }
      .distinctUntilChanged()
      .collectLatest { deadline ->
        if (deadline != null) {
          while (clock.now() < deadline) {
            delay(deadline - clock.now())
          }
          // Recheck access, eligibility and available slots after already queued mutations.
          submit {}
        }
      }
  }

  /** Check the volume once for the whole queue while the user may free space in another app. */
  private suspend fun observeStorage() {
    state
      .map { snapshot -> snapshot.downloads.any { it.status == Status.WaitingForStorage } }
      .distinctUntilChanged()
      .collectLatest { waiting ->
        while (waiting) {
          delay(30.seconds)
          submit { checkStorage() }
        }
      }
  }

  private suspend fun checkStorage() {
    if (availableBytes != Long.MAX_VALUE) {
      availableBytes = files.availableBytes() ?: Long.MAX_VALUE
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
      .collect { latest -> submit { applyDownloads(latest) } }
  }

  /** Completion and feed updates usually change the same ordered set of requests. */
  private suspend fun applyDownloads(latest: List<EpisodeDownload>) {
    failure = null
    if (
      removed.isNotEmpty() ||
        failedRemovals.isNotEmpty() ||
        rows.size != latest.size ||
        rows.indices.any { rows[it].downloadId != latest[it].downloadId }
    ) {
      val ids = latest.mapTo(mutableSetOf()) { it.downloadId }
      releaseDepartedDownloads(ids)
      // A queued observation can predate a remove command. Never restart a deleted request.
      removed.retainAll(ids)
      failedRemovals.retainAll(ids)
    }
    rows = if (removed.isEmpty()) latest else latest.filterNot { it.downloadId in removed }
    for (row in rows) {
      if (row.byteCount != null && attempts[row.downloadId]?.status is Status.Complete) {
        attempts.remove(row.downloadId)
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
      attempts.remove(id)
      try {
        files.delete(id)
      } catch (exception: CancellationException) {
        throw exception
      } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        failure = DownloadFailure.STORAGE
      }
    }
    checkStorage()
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
          // The transfer owns the saved bytes. A pause keeps the same request.
          attempt(id).status = Status.Pending
        }
      } catch (exception: CancellationException) {
        throw exception
      } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        attempt(id).status = Status.Failed(DownloadFailure.STORAGE)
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
        attempts.remove(id)
      } catch (exception: CancellationException) {
        throw exception
      } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        // Keep this request retryable while the other files still free space.
        attempt(id).status = Status.Failed(DownloadFailure.STORAGE)
        failedRemovals += id
      }
    }
    rows = rows.filterNot { it.downloadId in removed }
    failure = null
    checkStorage()
  }

  private fun attempt(id: Long) = attempts.getOrPut(id) { DownloadAttempt() }

  private fun status(
    row: EpisodeDownload,
    attempt: DownloadAttempt? = attempts[row.downloadId],
    previous: Status? = null,
  ): Status =
    attempt?.status
      ?: row.byteCount?.let { size ->
        if (
          previous is Status.Complete &&
            previous.byteCount == size &&
            previous.contentType == row.contentType
        ) {
          previous
        } else {
          Status.Complete(size, row.contentType)
        }
      }
      // Older profiles persisted full-disk failures. Reconsider those requests on startup.
      ?: row.failure
        ?.takeUnless { it == EpisodeDownload.Failure.INSUFFICIENT_STORAGE }
        ?.let { Status.Failed(DownloadFailure.valueOf(it.name)) }
      ?: Status.Pending

  private fun requested(row: EpisodeDownload): Boolean =
    row.origin == Origin.MANUAL || preferences.state.value.automaticQueue

  /** Report connection restrictions only after restoring access and the profile policy. */
  private fun waitingStatus(): Status.Waiting {
    val policy = preferences.state.value
    return when {
      !enabled() || !policy.isLoaded || policy.canTransfer -> Status.Pending
      policy.network == DownloadPreferences.Network.OFFLINE -> Status.WaitingForNetwork
      else -> Status.WaitingForWifi
    }
  }

  /** Pick the oldest eligible manual request before considering automatic downloads. */
  private inline fun nextDownload(eligible: (EpisodeDownload) -> Boolean): EpisodeDownload? {
    var next: EpisodeDownload? = null
    for (row in rows) {
      // Display order interleaves newer requests and batches that preserve queue order.
      if (next != null && !row.precedes(next)) {
        continue
      }
      if (requested(row) && eligible(row)) {
        next = row
      }
    }
    return next
  }

  private fun EpisodeDownload.precedes(other: EpisodeDownload): Boolean =
    if (origin == other.origin) downloadId < other.downloadId else origin == Origin.MANUAL

  /** Start older manual requests first, then fill free slots with automatic requests. */
  private fun CoroutineScope.publish() {
    val now = clock.now()
    val canStart = canTransfer()
    val waiting = waitingStatus()
    fun displayStatus(row: EpisodeDownload, previous: Status? = null): Status {
      val attempt = attempts[row.downloadId]
      val status = status(row = row, attempt = attempt, previous = previous)
      val retry = attempt?.retry
      return when {
        status != Status.Pending -> status
        retry != null && retry.at > now -> retry
        !canStart -> waiting
        availableBytes < (attempt?.requiredBytes ?: 1L) -> Status.WaitingForStorage
        else -> Status.Pending
      }
    }

    // Only two slots can open. Starting a transfer immediately marks it ineligible for the next.
    while (canStart && workers.size < MAX_TRANSFERS) {
      val next = nextDownload { displayStatus(it) == Status.Pending } ?: break
      start(next)
    }
    val previous = state.value.downloads
    val downloads = rows.mapIndexed { index, row ->
      val old = previous.getOrNull(index)
      row.toDownload(status = displayStatus(row, old?.status), previous = old)
    }
    state.value =
      State(
        downloads = downloads,
        isLoading = false,
        failure = if (failedRemovals.isEmpty()) failure else DownloadFailure.STORAGE,
      )
  }

  /**
   * Reuse unchanged rows when progress advances. A feed refresh can replace the episode in place.
   */
  private fun EpisodeDownload.toDownload(status: Status, previous: Download?): Download {
    val automatic = origin == Origin.AUTOMATIC
    if (
      previous != null &&
        previous.id == downloadId &&
        previous.episode === snapshot &&
        previous.automatic == automatic &&
        previous.status == status
    ) {
      return previous
    }
    return Download(id = downloadId, episode = snapshot, automatic = automatic, status = status)
  }

  private fun CoroutineScope.start(row: EpisodeDownload) {
    val id = row.downloadId
    attempt(id).requiredBytes = 1L
    attempt(id).status = Status.Downloading(bytes = 0, total = null)
    workers[id] = launch {
      val job = coroutineContext.job
      // The route or access can change between scheduling this worker and running it.
      if (!canTransfer() || !requested(row)) {
        submit {
          if (workers[id] === job) {
            workers.remove(id)
            attempt(id).status = Status.Pending
          }
        }
        return@launch
      }
      val result =
        try {
          transfer.download(id, row.sourceUrl) { bytes, total ->
            submit {
              if (workers[id] === job) {
                attempt(id).status = Status.Downloading(bytes = bytes, total = total)
              }
            }
          }
        } catch (_: CancellationException) {
          // A cancelled transport can leave the owning worker alive. Release its slot.
          currentCoroutineContext().ensureActive()
          EpisodeTransfer.Result.Failed(DownloadFailure.NETWORK)
        }
      submit {
        if (workers[id] === job) {
          workers.remove(id)
          when (result) {
            is EpisodeTransfer.Result.Complete ->
              complete(id = id, size = result.byteCount, contentType = result.contentType)
            is EpisodeTransfer.Result.Failed -> fail(id, result)
          }
        }
      }
    }
  }

  private suspend fun fail(id: Long, result: EpisodeTransfer.Result.Failed) {
    val reason = result.reason
    val failure =
      when (reason) {
        DownloadFailure.NETWORK -> {
          // A new profile session gives network failures a fresh budget, even after exhaustion.
          if (result.retryAfter == null && !canTransfer()) {
            attempt(id).status = Status.Pending
          } else {
            attempts[id] = attempt(id).networkFailure(result.retryAfter, clock.now())
          }
          return
        }
        DownloadFailure.INVALID_RESPONSE -> EpisodeDownload.Failure.INVALID_RESPONSE
        DownloadFailure.INSUFFICIENT_STORAGE -> {
          // Stop opening new connections until the next capacity check. Keep the row pending
          // so recovery does not depend on a database write to a full disk.
          availableBytes = 0L
          attempt(id).requiredBytes = result.requiredBytes
          attempt(id).status = Status.Pending
          return
        }
        DownloadFailure.STORAGE -> EpisodeDownload.Failure.STORAGE
      }
    attempt(id).status = Status.Failed(reason)
    database.failDownload(id, failure)
  }

  private suspend fun complete(id: Long, size: Long, contentType: String?) {
    // One failed write during recovery must not prevent deletion to free space.
    attempt(id).status =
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
