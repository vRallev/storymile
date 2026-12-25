package software.ralf.storymile.downloads

import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.job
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
) : DownloadRepository, Scoped {
  override val state: StateFlow<State>
    field = MutableStateFlow(State())

  private val commands = Channel<suspend () -> Unit>(Channel.UNLIMITED)
  private val workers = mutableMapOf<Long, Job>()
  private val statuses = mutableMapOf<Long, Status>()
  private val removed = mutableSetOf<Long>()
  private var rows = emptyList<EpisodeDownload>()
  private var failure: DownloadFailure? = null

  override fun onEnterScope(scope: Scope) {
    scope.launch {
      // No request can write a file until orphan cleanup has finished.
      restore()
      launch { observeDownloads() }
      launch {
        // Reconsider waiting requests even when the database did not change.
        gate.access.collect { access ->
          submit {
            if (access != DownloadGate.Access.ENABLED) {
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

  override fun download(episode: EpisodeSnapshot, automatic: Boolean) {
    if (!enabled()) {
      return
    }
    submit {
      if (enabled()) {
        database.requestDownload(episode, if (automatic) Origin.AUTOMATIC else Origin.MANUAL)
        failure = null
      }
    }
  }

  override fun retry(downloadId: Long) {
    if (!enabled()) {
      return
    }
    submit {
      if (enabled() && statuses[downloadId] is Status.Failed) {
        // A rename can succeed even when the subsequent database write fails.
        val size = files.publishedSize(downloadId)
        if (size != null && size > 0) {
          complete(id = downloadId, size = size, contentType = null)
        } else {
          database.resetDownload(downloadId)
          statuses[downloadId] = Status.Pending
        }
        failure = null
      }
    }
  }

  override fun cancel(downloadId: Long) {
    submit {
      val row = rows.find { it.downloadId == downloadId }
      if (row != null && status(row) !is Status.Complete) {
        remove(downloadId)
      }
    }
  }

  override fun delete(downloadId: Long) {
    submit { remove(downloadId) }
  }

  private fun submit(command: suspend () -> Unit) {
    commands.trySend(command)
  }

  private fun enabled(): Boolean = gate.access.value == DownloadGate.Access.ENABLED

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

  /** Keep refreshed feed details and manual promotions without losing in-flight progress. */
  private suspend fun observeDownloads() {
    database.downloads
      .retryWhen { cause, _ ->
        if (cause !is Exception || cause is CancellationException) {
          return@retryWhen false
        }
        submit { failure = DownloadFailure.STORAGE }
        delay(5_000)
        true
      }
      .collect { latest ->
        submit {
          val ids = latest.mapTo(mutableSetOf()) { it.downloadId }
          // A queued observation can predate a remove command. Never restart a deleted request.
          removed.retainAll(ids)
          rows = latest.filterNot { it.downloadId in removed }
          for (row in rows) {
            if (row.byteCount != null && statuses[row.downloadId] is Status.Complete) {
              statuses.remove(row.downloadId)
            }
          }
          failure = null
        }
      }
  }

  /** Preserve saved audio and pending requests when the profile loses download access. */
  private suspend fun pauseTransfers() {
    // Stop both workers before waiting for either one to release its file.
    val stopped = workers.toMap()
    workers.clear()
    for (job in stopped.values) {
      job.cancel()
    }
    for ((id, job) in stopped) {
      job.join()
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

  private suspend fun remove(id: Long) {
    workers.remove(id)?.cancelAndJoin()
    // Keep the request retryable if either operation fails.
    statuses[id] = Status.Failed(DownloadFailure.STORAGE)
    files.delete(id)
    database.removeDownload(id)
    removed += id
    rows = rows.filterNot { it.downloadId == id }
    statuses.remove(id)
    failure = null
  }

  private fun status(row: EpisodeDownload): Status =
    statuses[row.downloadId]
      ?: row.byteCount?.let { Status.Complete(it, row.contentType) }
      ?: Status.Pending

  /** Start older manual requests first, then fill free slots with automatic requests. */
  private fun CoroutineScope.publish() {
    if (enabled() && workers.size < MAX_TRANSFERS) {
      rows
        .asReversed()
        .filter { status(it) == Status.Pending }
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
    state.value = State(downloads = downloads, isLoading = false, failure = failure)
  }

  private fun CoroutineScope.start(row: EpisodeDownload) {
    val id = row.downloadId
    statuses[id] = Status.Downloading(bytes = 0, total = null)
    workers[id] = launch {
      val attempt = coroutineContext.job
      // Access can change between scheduling this worker and running it.
      if (!enabled()) {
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
            is EpisodeTransfer.Result.Failed -> fail(id, result.reason)
          }
        }
      }
    }
  }

  private fun fail(id: Long, reason: DownloadFailure) {
    statuses[id] = Status.Failed(reason)
    if (reason == DownloadFailure.INSUFFICIENT_STORAGE) {
      // Avoid opening one HTTP response per queued request on a full volume.
      for (pending in rows) {
        if (status(pending) == Status.Pending) {
          statuses[pending.downloadId] = Status.Failed(reason)
        }
      }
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

  private companion object {
    const val MAX_TRANSFERS = 2
  }
}
