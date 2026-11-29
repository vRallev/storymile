package software.ralf.storymile.player

import okio.IOException

/** Verifies a saved contiguous prefix against the response that will supply the remaining bytes. */
internal class EpisodePrefixVerifier(private val cache: EpisodeChunkCache.Reader) {
  suspend fun verify(
    transfer: EpisodeTransfer,
    entry: EpisodeChunkCache.Entry,
    trailing: ByteArray,
  ): EpisodeTransfer.Headers {
    val response = validateHeaders(transfer = transfer, length = entry.length)
    for (chunk in 0L until entry.firstMissingChunk()) {
      val saved = cache.read(entry = entry, chunk = chunk)
      if (saved == null || saved.size.toLong() != EpisodeChunkCache.CHUNK_SIZE) {
        throw EpisodeRepresentationChangedException()
      }
      verifyChunk(transfer = transfer, saved = saved)
    }
    verifyChunk(transfer = transfer, saved = trailing)
    return response
  }

  private suspend fun validateHeaders(
    transfer: EpisodeTransfer,
    length: Long?,
  ): EpisodeTransfer.Headers {
    val response = transfer.headers()
    if (response.status != 200) {
      throw IOException("Episode request failed with HTTP ${response.status}.")
    }
    if (response.length != null && response.length != length) {
      throw EpisodeRepresentationChangedException()
    }
    return response
  }

  private suspend fun verifyChunk(transfer: EpisodeTransfer, saved: ByteArray) {
    var offset = 0
    while (offset < saved.size) {
      val received = transfer.read(saved.size - offset)
      if (received.isEmpty() || received.indices.any { received[it] != saved[offset + it] }) {
        throw EpisodeRepresentationChangedException()
      }
      offset += received.size
    }
  }
}
