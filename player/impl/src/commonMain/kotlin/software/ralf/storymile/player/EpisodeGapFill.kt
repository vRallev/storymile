package software.ralf.storymile.player

import kotlinx.coroutines.coroutineScope
import software.ralf.storymile.http.HttpClient

internal class EpisodeGapFill(
  private val cache: EpisodeChunkCache.Reader,
  private val http: HttpClient,
  private val source: String,
) {
  suspend fun fill(initial: EpisodeChunkCache.Entry) {
    val length = initial.length ?: return
    if (initial.etag == null || !cache.canStoreComplete(length)) {
      return
    }
    var entry = initial
    while (!entry.complete) {
      entry = fillRange(entry = entry, length = length) ?: return
    }
  }

  private suspend fun fillRange(
    entry: EpisodeChunkCache.Entry,
    length: Long,
  ): EpisodeChunkCache.Entry? = coroutineScope {
    val first = entry.firstMissingChunk()
    val afterLast = entry.missingChunkEnd(first)
    val start = first * EpisodeChunkCache.CHUNK_SIZE
    val end = minOf(afterLast * EpisodeChunkCache.CHUNK_SIZE, length)
    if (start >= end) {
      return@coroutineScope null
    }
    val transfer =
      EpisodeTransfer(
        scope = this,
        client = http,
        source = source,
        start = start,
        endInclusive = end - 1,
      )
    try {
      val headers = transfer.headers()
      if (
        headers.rangeStart != start ||
          headers.rangeEnd != end ||
          headers.length != length ||
          headers.etag != entry.etag
      ) {
        return@coroutineScope null
      }
      storeRange(entry = entry, transfer = transfer, start = start, end = end)
    } finally {
      transfer.close()
    }
  }

  private suspend fun storeRange(
    entry: EpisodeChunkCache.Entry,
    transfer: EpisodeTransfer,
    start: Long,
    end: Long,
  ): EpisodeChunkCache.Entry? {
    var stored = entry
    var offset = start
    while (offset < end) {
      val count = minOf(end - offset, EpisodeChunkCache.CHUNK_SIZE).toInt()
      val bytes = readChunk(transfer = transfer, count = count) ?: return null
      if (offset + count == end && transfer.read(1).isNotEmpty()) {
        return null
      }
      stored =
        cache.write(chunk = offset / EpisodeChunkCache.CHUNK_SIZE, entry = stored, bytes = bytes)
          ?: return null
      offset += count
    }
    return stored
  }

  private suspend fun readChunk(transfer: EpisodeTransfer, count: Int): ByteArray? {
    val first = transfer.read(count)
    if (first.isEmpty()) {
      return null
    }
    if (first.size == count) {
      return first
    }
    // The verified range gives us the exact cache chunk size, including the final short chunk.
    val chunk = ByteArray(count)
    first.copyInto(chunk)
    var offset = first.size
    while (offset < count) {
      val bytes = transfer.read(count - offset)
      if (bytes.isEmpty()) {
        return null
      }
      bytes.copyInto(destination = chunk, destinationOffset = offset)
      offset += bytes.size
    }
    return chunk
  }
}
