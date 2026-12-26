package software.ralf.storymile.downloads

import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Named
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import software.ralf.storymile.downloads.EpisodeTransfer.Result.Complete
import software.ralf.storymile.downloads.EpisodeTransfer.Result.Failed
import software.ralf.storymile.http.HttpClient

/** Streams one episode into a private partial file. The owner serializes requests for each ID. */
@Inject
internal class EpisodeTransfer(
  private val http: HttpClient,
  private val files: EpisodeDownloadFiles,
  @Named("fakePodcastAudioStream")
  private val bundledAudio: suspend (String) -> HttpClient.StreamResponse? = { null },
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
      onDisk { files.discardPartial(downloadId) }
      // A bundled sample must pass the same size checks and report the same progress as a feed.
      val sample = bundledAudio(url)
      var result: Result = Failed(DownloadFailure.NETWORK)
      if (sample != null) {
        result = sample.receive(downloadId, onProgress)
      } else {
        http.getStream(url = url, start = null) { response ->
          result = response.receive(downloadId, onProgress)
        }
      }
      // Wait for the HTTP client to finish as well as reading the last byte.
      val received = result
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

  private suspend fun HttpClient.StreamResponse.receive(
    downloadId: Long,
    onProgress: (Long, Long?) -> Unit,
  ): Result {
    if (status == 408 || status == 429 || status in 500..599) {
      return Failed(DownloadFailure.NETWORK)
    }
    val type = header("Content-Type")?.substringBefore(';')?.trim()?.lowercase()
    // The client follows redirects. Reject partial responses and error pages returned as 200.
    if (status != 200 || header("Content-Range") != null || type.isDocument()) {
      return Failed(DownloadFailure.INVALID_RESPONSE)
    }
    val declared = header("Content-Length")?.trim()
    val total = declared?.toLongOrNull()
    if (declared != null && (total == null || total <= 0)) {
      return Failed(DownloadFailure.INVALID_RESPONSE)
    }

    return stream(downloadId = downloadId, total = total, type = type, onProgress = onProgress)
  }

  private fun String?.isDocument(): Boolean =
    this != null &&
      (startsWith("text/") ||
        endsWith("mpegurl") ||
        this == "application/json" ||
        this == "application/xhtml+xml" ||
        this == "application/dash+xml")

  private suspend fun HttpClient.StreamResponse.stream(
    downloadId: Long,
    total: Long?,
    type: String?,
    onProgress: (Long, Long?) -> Unit,
  ): Result {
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
    if (total != null && written != total) {
      return Failed(DownloadFailure.NETWORK)
    }
    return if (written > 0) Complete(written, type) else Failed(DownloadFailure.INVALID_RESPONSE)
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

  private fun storageFailure(exception: Exception): Failed {
    // Capacity is only an estimate. Other writers can fill the volume after a successful check.
    val full =
      generateSequence<Throwable>(exception) { it.cause }
        .any {
          val message = it.message.orEmpty()
          message.contains("ENOSPC") || message.contains("no space left", ignoreCase = true)
        }
    return Failed(if (full) DownloadFailure.INSUFFICIENT_STORAGE else DownloadFailure.STORAGE)
  }

  private class StorageFailure(val result: Failed) : Exception()

  sealed interface Result {
    /** The published file and its actual size are ready for the database. */
    data class Complete(val byteCount: Long, val contentType: String?) : Result

    /** The transfer stopped without publishing new audio. */
    data class Failed(val reason: DownloadFailure) : Result
  }
}
