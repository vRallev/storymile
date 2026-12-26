package software.ralf.storymile.downloads

import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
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
   * Reports bytes on disk and the optional total. A retry starts a new file. Cancellation
   * propagates to the caller. Only a complete response makes the audio playable.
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
    var result = attempt(downloadId, url, onProgress)
    if (result == Failed(DownloadFailure.NETWORK)) {
      delay(1_000)
      result = attempt(downloadId, url, onProgress)
    }
    if (result is Failed) {
      try {
        files.discardPartial(downloadId)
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
    // A feed URL can serve different ad inserts between requests. Without a persisted strong
    // validator we cannot safely append bytes from a second response.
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
    onDisk { files.discardPartial(downloadId) }
    var result: Result = Failed(DownloadFailure.NETWORK)
    source.stream(url) { response ->
      result = response.receive(downloadId, onProgress)
    }
    // Wait for the source to finish as well as reading the last byte.
    return result
  }

  private suspend fun HttpClient.StreamResponse.receive(
    downloadId: Long,
    onProgress: (Long, Long?) -> Unit,
  ): Result {
    val response = EpisodeResponse(status) { header(it) }
    response.failure?.let {
      return it
    }
    val total = response.total
    var free = onDisk { files.availableBytes() } ?: Long.MAX_VALUE
    if (free < (total ?: 1L)) {
      return Failed(DownloadFailure.INSUFFICIENT_STORAGE)
    }

    var written = 0L
    var checkedAt = 0L
    forEachBlock { bytes ->
      if (total != null && bytes.size > total - written) {
        return Failed(DownloadFailure.INVALID_RESPONSE)
      }
      // Querying the volume for each network packet can be expensive.
      if (written - checkedAt >= 4L * 1024 * 1024) {
        free = onDisk { files.availableBytes() } ?: Long.MAX_VALUE
        checkedAt = written
      }
      if (free < (total?.minus(written) ?: bytes.size.toLong())) {
        return Failed(DownloadFailure.INSUFFICIENT_STORAGE)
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

    /** The transfer stopped without publishing new audio. */
    data class Failed(val reason: DownloadFailure) : Result
  }
}
