package software.ralf.storymile.downloads

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import platform.Foundation.NSCocoaErrorDomain
import platform.Foundation.NSError
import platform.Foundation.NSFileWriteOutOfSpaceError
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSPOSIXErrorDomain
import platform.Foundation.NSURL
import platform.Foundation.NSURLErrorCannotCreateFile
import platform.Foundation.NSURLErrorCannotMoveFile
import platform.Foundation.NSURLErrorCannotWriteToFile
import platform.Foundation.NSURLErrorDomain
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSURLSessionDownloadDelegateProtocol
import platform.Foundation.NSURLSessionDownloadTask
import platform.Foundation.NSURLSessionTask
import platform.Foundation.NSURLSessionTaskStateRunning
import platform.Foundation.NSURLSessionTaskStateSuspended
import platform.Foundation.NSUnderlyingErrorKey
import platform.darwin.NSObject
import platform.posix.ENOSPC
import software.ralf.storymile.downloads.EpisodeTransfer.Result
import software.ralf.storymile.downloads.EpisodeTransfer.Result.Failed

/** All access to tasks and delegate callbacks runs on the main queue. */
@OptIn(ExperimentalForeignApi::class)
internal class IosDownloadSession(
  identifier: String,
  private val files: EpisodeDownloadFiles,
  private val policy: () -> IosDownloadPolicy,
) : NSObject(), NSURLSessionDownloadDelegateProtocol {
  private val session =
    NSURLSession.sessionWithConfiguration(
      configuration = configuration(identifier),
      delegate = this,
      delegateQueue = NSOperationQueue.mainQueue,
    )
  private val attempts = mutableMapOf<Long, Attempt>()
  private val events = Channel<Set<Long>>(Channel.CONFLATED)
  private val completed = mutableSetOf<Long>()
  private var recovering: (() -> Set<Long>)? = null

  /** Delegate callbacks may run before the system returns the list of outstanding tasks. */
  suspend fun reconnect(active: () -> Set<Long>) {
    recovering = active
    val existing = CompletableDeferred<List<*>>()
    session.getAllTasksWithCompletionHandler { existing.complete(it.orEmpty()) }
    for (task in existing.await().filterIsInstance<NSURLSessionTask>()) {
      // Pending requests may have lost their slot to a higher priority manual request.
      attempt(task)?.pause() ?: task.cancel()
    }
    recovering = null
  }

  /** Stops orphaned tasks, including those restored before their worker attached. */
  fun retain(active: Set<Long>) {
    completed.retainAll(active)
    val current = policy()
    for ((id, attempt) in attempts.toMap()) {
      if (
        id !in active ||
          (!current.matches(attempt.task.originalRequest) && !attempt.result.isCompleted)
      ) {
        attempts.remove(id)
        attempt.cancel()
        // Recovery can deliver a file before a pending worker attaches. Deletion or sign-out
        // during that interval has no worker to clean up the partial.
        if (attempt.progress == null && attempt.received is Result.Complete) {
          attempt.file.discard()
        }
      }
    }
  }

  /** Reattach to the same native task after a relaunch or a temporary loss of connectivity. */
  suspend fun download(downloadId: Long, url: String, onProgress: (Long, Long?) -> Unit): Result? {
    val attempt =
      attempts[downloadId]
        ?: run {
          val request = policy().request(url) ?: return Failed(DownloadFailure.INVALID_RESPONSE)
          val task = session.downloadTaskWithRequest(request)
          task.taskDescription = downloadId.toString()
          Attempt(downloadId, task, files).also { attempts[downloadId] = it }
        }
    // Keep the suspended task and its temporary file until there is room for the rest.
    if (attempt.task.state == NSURLSessionTaskStateSuspended) {
      val capacity = attempt.file.availableBytes()
      val remaining =
        (attempt.task.countOfBytesExpectedToReceive - attempt.task.countOfBytesReceived)
          .coerceAtLeast(1L)
      if (capacity != null && capacity < remaining) {
        return Failed(DownloadFailure.INSUFFICIENT_STORAGE, requiredBytes = remaining)
      }
    }
    attempt.progress = onProgress
    try {
      if (attempt.task.state == NSURLSessionTaskStateSuspended) {
        val current = policy()
        if (!current.canStart || !current.matches(attempt.task.originalRequest)) {
          return null
        }
        attempt.resume()
      }
      return attempt.result.await()
    } finally {
      if (attempts[downloadId] === attempt) {
        if (
          !currentCoroutineContext().isActive && policy().canPause(attempt.task.originalRequest)
        ) {
          // Keep the system temporary file with its task. If the user removes a paused
          // download, retain() cancels the task when the repository publishes the removal.
          attempt.pause()
        } else {
          attempts.remove(downloadId)
          attempt.cancel()
        }
      }
    }
  }

  /** Receives events even if delegate delivery raced the app delegate's wake callback. */
  suspend fun awaitEvents(): Set<Long> = events.receive()

  /** Invalidate before the user scope deletes its storage. */
  fun close() {
    recovering = null
    retain(emptySet())
    events.cancel()
    session.invalidateAndCancel()
  }

  override fun URLSession(
    session: NSURLSession,
    downloadTask: NSURLSessionDownloadTask,
    didWriteData: Long,
    totalBytesWritten: Long,
    totalBytesExpectedToWrite: Long,
  ) {
    val attempt = attempt(downloadTask) ?: return
    val total = totalBytesExpectedToWrite.takeIf { it > 0 }
    // While suspended, iOS reports disk failures through didCompleteWithError instead.
    if (totalBytesWritten >= attempt.nextCheck) {
      attempt.nextCheck = totalBytesWritten + 4L * 1024 * 1024
      val free = attempt.file.availableBytes()
      val remaining = total?.minus(totalBytesWritten) ?: 1L
      if (free != null && free < remaining) {
        // Release the worker, but let the next attempt reattach to the same system download.
        attempt.pause()
        attempts[attempt.id] = Attempt(attempt.id, downloadTask, files)
        attempt.result.complete(
          Failed(DownloadFailure.INSUFFICIENT_STORAGE, requiredBytes = remaining),
        )
        return
      }
    }
    attempt.progress?.invoke(totalBytesWritten, total)
  }

  override fun URLSession(
    session: NSURLSession,
    downloadTask: NSURLSessionDownloadTask,
    didFinishDownloadingToURL: NSURL,
  ) {
    val attempt = attempt(downloadTask) ?: return
    if (attempt.result.isCompleted) {
      return
    }
    // The system deletes this temporary file as soon as we return. A same-volume rename avoids
    // copying the audio or blocking the main queue on a second full-file write.
    attempt.received =
      attempt.file.receive(
        response = downloadTask.response as? NSHTTPURLResponse,
        location = didFinishDownloadingToURL,
      )
  }

  override fun URLSession(
    session: NSURLSession,
    task: NSURLSessionTask,
    didCompleteWithError: NSError?,
  ) {
    val attempt = attempt(task) ?: return
    completed += attempt.id
    attempt.result.complete(
      if (didCompleteWithError != null) Failed(didCompleteWithError.failure(attempt.file))
      else attempt.received ?: Failed(DownloadFailure.NETWORK),
    )
  }

  override fun URLSessionDidFinishEventsForBackgroundURLSession(session: NSURLSession) {
    events.trySend(completed.toSet())
    completed.clear()
  }

  /** Task identifiers distinguish retries of the same durable request. */
  private fun attempt(task: NSURLSessionTask): Attempt? {
    val id = task.taskDescription?.toLongOrNull() ?: return null
    val existing = attempts[id]
    if (existing != null) {
      return existing.takeIf { it.task.taskIdentifier == task.taskIdentifier }
    }
    val active = recovering ?: return null
    if (id !in active()) {
      return null
    }
    return Attempt(id, task, files).also { attempts[id] = it }
  }

  private fun NSError.failure(file: IosDownloadFile): DownloadFailure {
    val full =
      generateSequence(this) { it.userInfo[NSUnderlyingErrorKey] as? NSError }
        .any {
          (it.domain == NSCocoaErrorDomain && it.code == NSFileWriteOutOfSpaceError) ||
            (it.domain == NSPOSIXErrorDomain && it.code == ENOSPC.toLong())
        }
    return when {
      full -> DownloadFailure.INSUFFICIENT_STORAGE
      domain == NSURLErrorDomain &&
        code in
          setOf(
            NSURLErrorCannotWriteToFile,
            NSURLErrorCannotCreateFile,
            NSURLErrorCannotMoveFile,
          ) ->
        if (file.availableBytes() == 0L) DownloadFailure.INSUFFICIENT_STORAGE
        else DownloadFailure.STORAGE
      else -> DownloadFailure.NETWORK
    }
  }

  companion object {
    /** Keep profile downloads out of the shared HTTP cache and credential stores. */
    private fun configuration(identifier: String) =
      NSURLSessionConfiguration.backgroundSessionConfigurationWithIdentifier(identifier).apply {
        URLCache = null
        HTTPCookieStorage = null
        URLCredentialStorage = null
      }

    /** Reconnect only to invalidate a retired profile's outstanding native work. */
    fun cancel(identifier: String) {
      NSURLSession.sessionWithConfiguration(
          configuration = configuration(identifier),
          delegate = RetiredProfile(),
          delegateQueue = NSOperationQueue.mainQueue,
        )
        .invalidateAndCancel()
    }
  }

  /** Leave any temporary file for iOS to remove. The profile no longer has a destination. */
  private class RetiredProfile : NSObject(), NSURLSessionDownloadDelegateProtocol {
    override fun URLSession(
      session: NSURLSession,
      downloadTask: NSURLSessionDownloadTask,
      didFinishDownloadingToURL: NSURL,
    ) = Unit
  }

  /** One OS task can finish before the original repository worker reconnects. */
  private class Attempt(val id: Long, val task: NSURLSessionTask, files: EpisodeDownloadFiles) {
    val file = IosDownloadFile { checkNotNull(files.partialPath(id)) }
    var progress: ((Long, Long?) -> Unit)? = null
    var received: Result? = null
    var nextCheck = 0L
    // Null tells a still-attached worker to recheck policy before replacing the request.
    val result = CompletableDeferred<Result?>()

    /** Show saved progress while the system waits for the server to respond. */
    fun resume() {
      val bytes = task.countOfBytesReceived
      if (bytes > 0) {
        progress?.invoke(bytes, task.countOfBytesExpectedToReceive.takeIf { it > 0 })
      }
      task.resume()
    }

    /** Detach the worker so a late callback cannot report progress to a released slot. */
    fun pause() {
      progress = null
      if (task.state == NSURLSessionTaskStateRunning) {
        task.suspend()
      }
    }

    fun cancel() {
      if (!result.isCompleted) {
        task.cancel()
        result.complete(null)
      }
    }
  }
}
