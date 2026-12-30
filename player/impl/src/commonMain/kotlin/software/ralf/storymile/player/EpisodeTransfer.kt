package software.ralf.storymile.player

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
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
  // The reader owns each delivered packet until it consumes the last byte.
  private var pending: ByteArray? = null
  private var offset = 0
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

  /** Deliver a whole packet directly or a caller-owned slice when the player asks for less. */
  suspend fun read(maxBytes: Int): ByteArray {
    val packet =
      pending
        ?: run {
          val result = chunks.receiveCatching()
          result.exceptionOrNull()?.let { throw it }
          val chunk = result.getOrNull() ?: return ByteArray(0)
          if (chunk.size <= maxBytes) {
            return chunk
          }
          pending = chunk
          chunk
        }
    val end = offset + minOf(maxBytes, packet.size - offset)
    val part = packet.copyOfRange(fromIndex = offset, toIndex = end)
    if (end == packet.size) {
      pending = null
      offset = 0
    } else {
      offset = end
    }
    return part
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
