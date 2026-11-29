package software.ralf.storymile.player

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.Buffer
import okio.IOException
import software.ralf.storymile.http.HttpClient

internal class SharedEpisodeBytes(
  owner: CoroutineScope,
  private val http: HttpClient,
  private val cache: EpisodeChunkCache,
  private val source: String,
  private val key: String,
  private val sourceHash: String,
) : EpisodeBytes {
  private val lifetime = SupervisorJob(owner.coroutineContext[Job])
  private val scope = CoroutineScope(owner.coroutineContext + lifetime)
  private val lock = Mutex()
  private val staging = Buffer()
  private var diskAvailable = true
  private var writeCache = true
  private var entry: EpisodeChunkCache.Entry? = null
  private var cachedChunk: Pair<Long, ByteArray>? = null
  private var information: EpisodeByteInfo? = null
  private var transfer: EpisodeTransfer? = null
  private var headers: EpisodeTransfer.Headers? = null
  private var cursor = 0L

  override suspend fun info(): EpisodeByteInfo = access {
    initialize()
    checkNotNull(information)
  }

  override suspend fun read(position: Long, maxBytes: Int): ByteArray = access {
    require(position >= 0 && maxBytes > 0)
    initialize()
    if (information?.length?.let { position >= it } == true) {
      return@access ByteArray(0)
    }
    cachedAt(position = position, maxBytes = maxBytes)?.let {
      return@access it
    }

    val readAhead =
      if (information?.supportsRanges == true) 64 * 1024L else EpisodeChunkCache.CHUNK_SIZE
    if (transfer == null || position < cursor || position - cursor >= readAhead) {
      connect(position)
    }
    while (cursor < position) {
      val skipped = next(minOf(position - cursor, 64 * 1024L).toInt())
      if (skipped.isEmpty()) {
        return@access skipped
      }
    }
    next(maxBytes)
  }

  override fun close() {
    lifetime.cancel()
  }

  private suspend fun cachedAt(position: Long, maxBytes: Int): ByteArray? {
    val stored = entry ?: return null
    if (position < stored.storedBytes) {
      val index = position / EpisodeChunkCache.CHUNK_SIZE
      val bytes =
        cachedChunk?.takeIf { it.first == index }?.second
          ?: disk { cache.read(key = key, entry = stored, chunk = index) }
      val offset = (position % EpisodeChunkCache.CHUNK_SIZE).toInt()
      if (bytes != null && offset < bytes.size) {
        cachedChunk = index to bytes
        return bytes.copyOfRange(
          fromIndex = offset,
          toIndex = offset + minOf(maxBytes, bytes.size - offset),
        )
      }
      discardEntry()
      connect(0)
      return null
    }
    val offset = position - stored.storedBytes
    if (offset >= staging.size) {
      return null
    }
    val bytes = Buffer()
    staging.copyTo(
      out = bytes,
      offset = offset,
      byteCount = minOf(staging.size - offset, maxBytes.toLong()),
    )
    return bytes.readByteArray()
  }

  private suspend fun initialize() {
    if (information != null) {
      return
    }
    val stored = disk { cache.find(key) }
    entry = stored
    if (stored != null && stored.sourceHash == sourceHash) {
      if (stored.complete) {
        information =
          EpisodeByteInfo(
            length = stored.length,
            contentType = stored.contentType,
            supportsRanges = true,
          )
        return
      }
      if (stored.etag != null && stored.storedBytes > 0) {
        val resumed = start(stored.storedBytes)
        if (
          resumed.rangeStart == stored.storedBytes &&
            resumed.etag == stored.etag &&
            (stored.length == null || resumed.length == stored.length)
        ) {
          accept(resumed)
          return
        }
      }
    }
    if (stored != null) {
      discardEntry()
    }
    connect(0)
  }

  private suspend fun connect(position: Long) {
    val response = start(position.takeIf { it > 0 })
    val accepted =
      if (position > 0 && response.status != 200 && response.rangeStart != position) {
        start(null)
      } else {
        response
      }
    if (accepted.status != 200 && (accepted.status != 206 || accepted.rangeStart == null)) {
      throw IOException("Episode request failed with HTTP ${accepted.status}.")
    }
    val stored = entry
    if (stored != null && shouldDiscard(stored = stored, response = accepted)) {
      discardEntry()
    }
    accept(accepted)
  }

  private fun shouldDiscard(
    stored: EpisodeChunkCache.Entry,
    response: EpisodeTransfer.Headers,
  ): Boolean =
    (stored.storedBytes > 0 || staging.size > 0) &&
      (stored.etag == null ||
        stored.etag != response.etag ||
        (stored.length != null && response.length != null && stored.length != response.length))

  private suspend fun start(position: Long?): EpisodeTransfer.Headers {
    transfer?.close()
    val next = EpisodeTransfer(scope = scope, client = http, source = source, start = position)
    transfer = next
    return next.headers()
  }

  private fun accept(response: EpisodeTransfer.Headers) {
    headers = response
    cursor = response.rangeStart ?: 0
    information =
      EpisodeByteInfo(
        length = response.length,
        contentType = response.contentType ?: entry?.contentType,
        supportsRanges = response.supportsRanges,
      )
    if (writeCache && diskAvailable && entry == null) {
      entry =
        EpisodeChunkCache.Entry(
          sourceHash = sourceHash,
          contentType = response.contentType,
          length = response.length,
          etag = response.etag,
        )
    }
  }

  private suspend fun next(maxBytes: Int): ByteArray {
    var response = checkNotNull(headers)
    val length = information?.length
    if (length != null && cursor >= length) {
      finish()
      return ByteArray(0)
    }
    if (response.rangeEnd == cursor) {
      val position = cursor
      connect(position)
      response = checkNotNull(headers)
      if (cursor != position) {
        throw IOException("Could not continue the episode at byte $position.")
      }
    }

    val end = response.rangeEnd ?: information?.length
    val count = minOf(maxBytes.toLong(), end?.minus(cursor) ?: maxBytes.toLong()).toInt()
    if (count <= 0) {
      throw IOException("The episode response advertised an invalid byte range.")
    }
    val offset = cursor
    val bytes = readTransfer(count = count, end = end)
    val complete = bytes.isEmpty() || cursor == information?.length
    save(offset = offset, bytes = bytes, complete = complete)
    if (complete) {
      finish()
    }
    return bytes
  }

  private suspend fun readTransfer(count: Int, end: Long?): ByteArray {
    val current = checkNotNull(transfer)
    val bytes = current.read(count)
    cursor += bytes.size
    if (end != null) {
      if (bytes.isEmpty() && cursor < end) {
        throw IOException("The episode response ended at byte $cursor before byte $end.")
      }
      if (cursor == end && current.read(1).isNotEmpty()) {
        throw IOException("The episode response exceeded its advertised length.")
      }
    }
    return bytes
  }

  private suspend fun save(offset: Long, bytes: ByteArray, complete: Boolean) {
    val stored = entry ?: return
    if (
      !writeCache ||
        !diskAvailable ||
        stored.complete ||
        cursor == 0L ||
        offset != stored.storedBytes + staging.size
    ) {
      return
    }
    staging.write(bytes)
    if (staging.size >= EpisodeChunkCache.CHUNK_SIZE) {
      val chunk = staging.readByteArray(EpisodeChunkCache.CHUNK_SIZE)
      val completeLength = cursor.takeIf { complete && staging.size == 0L }
      persist(entry = stored, bytes = chunk, completeLength = completeLength)
    }
    if (complete) {
      val remaining = entry ?: return
      if (!remaining.complete) {
        persist(entry = remaining, bytes = staging.readByteArray(), completeLength = cursor)
      }
    }
  }

  private suspend fun persist(
    entry: EpisodeChunkCache.Entry,
    bytes: ByteArray,
    completeLength: Long?,
  ) {
    val updated = disk {
      cache.append(key = key, entry = entry, bytes = bytes, completeLength = completeLength)
    }
    if (updated == null) {
      staging.clear()
      writeCache = false
    }
    this.entry = updated ?: entry.takeIf { it.storedBytes > 0 }
  }

  private suspend fun discardEntry() {
    val stored = entry
    val persisted = stored != null && (stored.storedBytes > 0 || stored.complete)
    if (stored != null && persisted) {
      disk { cache.remove(key = key, expected = stored) }
    }
    staging.clear()
    cachedChunk = null
    entry = null
  }

  private fun finish() {
    information = information?.copy(length = cursor)
    stopTransfer()
  }

  private fun stopTransfer() {
    transfer?.close()
    transfer = null
  }

  private suspend inline fun <T> access(action: () -> T): T = lock.withLock {
    lifetime.ensureActive()
    try {
      action()
    } catch (failure: Exception) {
      // A canceled receive can consume a network block before it reaches the reader.
      stopTransfer()
      throw failure
    }
  }

  private suspend inline fun <T> disk(action: () -> T): T? {
    if (!diskAvailable) {
      return null
    }
    return try {
      action()
    } catch (failure: CancellationException) {
      throw failure
    } catch (_: Exception) {
      diskAvailable = false
      null
    }
  }
}
