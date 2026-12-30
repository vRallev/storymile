package software.ralf.storymile.downloads

import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import software.ralf.storymile.downloads.EpisodeTransfer.Result.Complete
import software.ralf.storymile.downloads.EpisodeTransfer.Result.Failed
import software.ralf.storymile.http.HttpClient
import software.ralf.storymile.podcast.EpisodeAudioSource

/** Streams one episode into a private partial file. The owner serializes requests for each ID. */
@Inject
class EpisodeTransfer
internal constructor(
  private val source: EpisodeAudioSource,
  private val files: EpisodeDownloadFiles,
  private val background: BackgroundEpisodeTransfer = BackgroundEpisodeTransfer { _, _, _ -> null },
) {
  /**
   * Reports progress across attempts, including bytes saved before an interruption. Only a complete
   * response makes the audio playable.
   */
  suspend fun download(
    downloadId: Long,
    url: String,
    onProgress: (Long, Long?) -> Unit,
  ): Result {
    // HLS manifests point to separate segments and cannot be played offline as one file.
    if (url.substringBefore('?').substringBefore('#').endsWith(".m3u8", ignoreCase = true)) {
      return Failed(DownloadFailure.INVALID_RESPONSE)
    }
    // Return after one attempt so the repository can release the slot during backoff.
    val result = attempt(downloadId, url, onProgress)
    if (result is Failed) {
      try {
        val temporary =
          result.reason == DownloadFailure.NETWORK ||
            result.reason == DownloadFailure.INSUFFICIENT_STORAGE
        if (!temporary || files.resume(downloadId) == null) {
          // Without a validator the next attempt also needs room for the discarded bytes.
          val discarded =
            if (result.reason == DownloadFailure.INSUFFICIENT_STORAGE) {
              files.partialSize(downloadId)
            } else {
              0L
            }
          files.resetPartial(downloadId)
          return result.copy(requiredBytes = result.requiredBytes + discarded)
        }
      } catch (failure: CancellationException) {
        throw failure
      } catch (failure: Exception) {
        return storageFailure(failure)
      }
    }
    return result
  }

  private suspend fun attempt(
    downloadId: Long,
    url: String,
    onProgress: (Long, Long?) -> Unit,
  ): Result {
    try {
      // A native task may already have delivered its file during a background relaunch.
      val received =
        background.download(downloadId, url, onProgress) ?: stream(downloadId, url, onProgress)
      if (received is Complete) {
        currentCoroutineContext().ensureActive()
        onDisk { files.publish(downloadId = downloadId, byteCount = received.byteCount) }
      }
      return received
    } catch (failure: CancellationException) {
      throw failure
    } catch (failure: StorageFailure) {
      return failure.result
    } catch (_: Exception) {
      currentCoroutineContext().ensureActive()
      return Failed(DownloadFailure.NETWORK)
    }
  }

  private suspend fun stream(
    downloadId: Long,
    url: String,
    onProgress: (Long, Long?) -> Unit,
  ): Result {
    suspend fun request(saved: EpisodeDownloadFiles.Resume?): Result? {
      val resume = saved?.let { EpisodeAudioSource.Resume(it.offset, it.etag) }
      var result: Result? = null
      source.stream(url, resume) { response ->
        val headers = EpisodeResponse(response.status, saved) { response.header(it) }
        if (!headers.restart) {
          result = response.receive(downloadId, headers, onProgress)
        }
      }
      return result
    }

    try {
      val saved = onDisk { files.resume(downloadId) }
      if (saved != null) {
        onProgress(saved.offset, saved.total)
        request(saved)?.let {
          return it
        }
        // Close the rejected response before opening one full request.
        onDisk { files.resetPartial(downloadId) }
      }
      return checkNotNull(request(null))
    } catch (failure: CancellationException) {
      // A policy pause can leave a stream without a usable validator. Release its disk space.
      withContext(NonCancellable) {
        if (files.resume(downloadId) == null) {
          files.resetPartial(downloadId)
        }
      }
      throw failure
    }
  }

  private suspend fun HttpClient.StreamResponse.receive(
    downloadId: Long,
    response: EpisodeResponse,
    onProgress: (Long, Long?) -> Unit,
  ): Result {
    response.failure?.let {
      return it
    }
    val total = response.total
    var written = response.offset
    if (written == 0L) {
      // A server can ignore Range or return a replacement recording in this same response.
      onDisk { files.resetPartial(downloadId = downloadId, etag = response.etag, total = total) }
    }
    var free = onDisk { files.availableBytes() } ?: Long.MAX_VALUE
    val remaining = total?.minus(written) ?: 1L
    if (free < remaining) {
      return Failed(DownloadFailure.INSUFFICIENT_STORAGE, requiredBytes = remaining)
    }

    var checkedAt = written
    forEachBlock { bytes ->
      if (total != null && bytes.size > total - written) {
        return Failed(DownloadFailure.INVALID_RESPONSE)
      }
      // Querying the volume for each network packet can be expensive.
      if (written - checkedAt >= 4L * 1024 * 1024) {
        free = onDisk { files.availableBytes() } ?: Long.MAX_VALUE
        checkedAt = written
      }
      val required = total?.minus(written) ?: bytes.size.toLong()
      if (free < required) {
        return Failed(DownloadFailure.INSUFFICIENT_STORAGE, requiredBytes = required)
      }
      onDisk { files.append(downloadId = downloadId, offset = written, bytes = bytes) }
      written += bytes.size
      free -= bytes.size
      onProgress(written, total)
    }
    return response.finish(written)
  }

  private suspend inline fun HttpClient.StreamResponse.forEachBlock(emit: (ByteArray) -> Unit) {
    // Show progress immediately. Then batch small packets to avoid opening the file for each one.
    val blockSize = 128 * 1024
    currentCoroutineContext().ensureActive()
    val first = read(blockSize)
    if (first.isEmpty()) {
      return
    }
    emit(first)

    val buffer = ByteArray(blockSize)
    var size = 0
    while (true) {
      currentCoroutineContext().ensureActive()
      val packet = read(blockSize - size)
      if (packet.isEmpty()) {
        if (size > 0) {
          emit(buffer.copyOf(size))
        }
        return
      }
      packet.copyInto(destination = buffer, destinationOffset = size)
      size += packet.size
      if (size == blockSize) {
        emit(buffer)
        size = 0
      }
    }
  }

  // File errors inside the stream callback must never trigger an HTTP retry.
  private inline fun <T> onDisk(block: () -> T): T =
    try {
      block()
    } catch (failure: CancellationException) {
      throw failure
    } catch (failure: Exception) {
      throw StorageFailure(storageFailure(failure))
    }

  internal companion object {
    fun storageFailure(exception: Exception): Failed {
      // Capacity is only an estimate. Other writers can fill the volume after a successful check.
      val full =
        generateSequence<Throwable>(exception) { it.cause }
          .any {
            val message = it.message.orEmpty()
            message.contains("ENOSPC") || message.contains("no space left", ignoreCase = true)
          }
      return Failed(if (full) DownloadFailure.INSUFFICIENT_STORAGE else DownloadFailure.STORAGE)
    }
  }

  private class StorageFailure(val result: Failed) : Exception()

  sealed interface Result {
    /** The published file and its actual size are ready for the database. */
    data class Complete(val byteCount: Long, val contentType: String?) : Result

    /** A shortage waits for [requiredBytes] on disk. A server delay uses [retryAfter]. */
    data class Failed(
      val reason: DownloadFailure,
      val retryAfter: String? = null,
      val requiredBytes: Long = 1L,
    ) : Result
  }
}
