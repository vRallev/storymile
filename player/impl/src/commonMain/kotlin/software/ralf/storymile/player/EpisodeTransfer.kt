package software.ralf.storymile.player

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import okio.Buffer
import software.ralf.storymile.http.HttpClient

internal class EpisodeTransfer(
  scope: CoroutineScope,
  client: HttpClient,
  source: String,
  val start: Long?,
  endInclusive: Long? = null,
) {
  private val metadata = CompletableDeferred<Headers>()
  private val chunks = Channel<ByteArray>()
  private val pending = Buffer()
  private val job =
    scope
      .launch {
        try {
          client.getStream(url = source, start = start, endInclusive = endInclusive) { response ->
            val headers = response.headers()
            metadata.complete(headers)
            if (
              headers.status == 200 || headers.rangeStart == start && headers.rangeStart != null
            ) {
              while (true) {
                val bytes = response.read(64 * 1024)
                if (bytes.isEmpty()) {
                  break
                }
                chunks.send(bytes)
              }
            }
          }
          chunks.close()
        } catch (failure: Exception) {
          metadata.completeExceptionally(failure)
          chunks.close(failure)
        }
      }
      .also { transfer ->
        transfer.invokeOnCompletion { failure ->
          metadata.cancel()
          chunks.close(failure)
        }
      }

  suspend fun headers(): Headers = metadata.await()

  suspend fun read(maxBytes: Int): ByteArray {
    if (pending.size == 0L) {
      val result = chunks.receiveCatching()
      result.exceptionOrNull()?.let { throw it }
      val chunk = result.getOrNull() ?: return ByteArray(0)
      if (chunk.size <= maxBytes) {
        return chunk
      }
      // Keep the remainder only when the consumer asks for part of a network block.
      pending.write(chunk)
    }
    return pending.readByteArray(minOf(pending.size, maxBytes.toLong()))
  }

  fun close() {
    job.cancel()
  }

  private fun HttpClient.StreamResponse.headers(): Headers {
    val match = if (status == 206) header("Content-Range")?.let { range.matchEntire(it) } else null
    val rangeStart = match?.groupValues?.get(1)?.toLongOrNull()
    val rangeEnd = match?.groupValues?.get(2)?.toLongOrNull()
    val length =
      if (status == 206) {
        match?.groupValues?.get(3)?.toLongOrNull()
      } else {
        header("Content-Length")?.toLongOrNull()?.takeIf { it >= 0 }
      }
    val hasValidRange =
      rangeStart != null &&
        rangeEnd != null &&
        rangeEnd in rangeStart until Long.MAX_VALUE &&
        (length == null || rangeEnd < length)
    return Headers(
      status = status,
      contentType = header("Content-Type"),
      etag = header("ETag")?.takeIf { it.length >= 2 && it.first() == '"' && it.last() == '"' },
      length = length,
      rangeStart = rangeStart?.takeIf { hasValidRange },
      rangeEnd = rangeEnd?.takeIf { hasValidRange }?.plus(1),
      supportsRanges = hasValidRange || header("Accept-Ranges").equals("bytes", ignoreCase = true),
    )
  }

  private companion object {
    val range = Regex("""bytes (\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE)
  }

  data class Headers(
    val status: Int,
    val contentType: String?,
    val etag: String?,
    val length: Long?,
    val rangeStart: Long?,
    val rangeEnd: Long?,
    val supportsRanges: Boolean,
  )
}
