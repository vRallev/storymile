package software.ralf.storymile.player

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.Buffer
import okio.IOException
import software.ralf.storymile.downloads.DownloadedAudio
import software.ralf.storymile.http.HttpClient
import software.ralf.storymile.podcast.EpisodeKey

internal class SharedEpisodeBytes(
  owner: CoroutineScope,
  private val http: HttpClient,
  private val cache: EpisodeChunkCache.Reader?,
  private val openAudio: suspend (EpisodeKey) -> DownloadedAudio?,
  private val source: String,
  private val sourceHash: String,
) : EpisodeBytes {
  private val lifetime = SupervisorJob(owner.coroutineContext[Job])
  private val scope = CoroutineScope(owner.coroutineContext + lifetime)
  // A Desktop seek scan can race the first playback read. Resolve the source only once for both.
  private val downloaded =
    cache?.episode?.let {
      scope.async(start = CoroutineStart.LAZY) { openDownload() }
    }
  private val lock = Mutex()
  private val staging = Buffer()
  private var diskAvailable = true
  private var writeCache = cache != null
  private var entry: EpisodeChunkCache.Entry? = null
  private var resumedEntry: EpisodeChunkCache.Entry? = null
  private var representationFailure: EpisodeRepresentationChangedException? = null
  private var cachedChunk: Pair<Long, ByteArray>? = null
  private var information: EpisodeByteInfo? = null
  private var transfer: EpisodeTransfer? = null
  private var prefixVerification: Deferred<Pair<EpisodeTransfer.Headers, Long>>? = null
  private var headers: EpisodeTransfer.Headers? = null
  private var cursor = 0L
  private var stagingStart = 0L
  private var gapFill: Job? = null
  private val replaysUnversionedPrefix: Boolean
    get() = resumedEntry?.let { it.etag == null } == true

  private suspend fun openDownload(): Download? {
    val episode = cache?.episode ?: return null
    return try {
      openAudio(episode)?.let { Download(it) }
    } catch (failure: CancellationException) {
      throw failure
    } catch (_: Exception) {
      // A storage failure must not block cache or network playback.
      null
    }
  }

  /** Fills the cache from the first missing chunk until the episode ends or storage fills up. */
  suspend fun prefetch() {
    val reader = cache ?: return
    if (downloaded?.await() != null) {
      return
    }
    val saved = reader.find()?.takeIf { it.sourceHash == sourceHash }
    if (saved?.complete == true) {
      return
    }
    var position = (saved?.firstMissingChunk() ?: 0L) * EpisodeChunkCache.CHUNK_SIZE
    while (reader.canStoreComplete(position + 1)) {
      val bytes = read(position = position, maxBytes = EpisodeChunkCache.CHUNK_SIZE.toInt())
      if (bytes.isEmpty() || entry?.complete == true || !diskAvailable || !writeCache) {
        return
      }
      position += bytes.size
    }
    // An unknown-length episode can end exactly at the cache limit. Read EOF to record its length.
    if ((information?.length ?: saved?.length) == null && reader.canStoreComplete(position)) {
      read(position = position, maxBytes = 1)
    }
  }

  override suspend fun info(): EpisodeByteInfo = access {
    downloaded?.await()?.let {
      return@access it.info()
    }
    initialize()
    checkNotNull(information)
  }

  override suspend fun read(position: Long, maxBytes: Int): ByteArray = access {
    require(position >= 0 && maxBytes > 0)
    downloaded?.await()?.let {
      return@access it.read(position = position, maxBytes = maxBytes)
    }
    initialize()
    if (information?.length?.let { position >= it } == true) {
      return@access ByteArray(0)
    }
    cachedAt(position = position, maxBytes = maxBytes)?.let {
      return@access it
    }
    if (stopGapFill()) {
      cachedAt(position = position, maxBytes = maxBytes)?.let {
        return@access it
      }
    }

    connectForRead(position)
    while (cursor < position) {
      val skipped = next(minOf(position - cursor, 64 * 1024L).toInt())
      if (skipped.isEmpty()) {
        return@access skipped
      }
    }
    next(maxBytes)
  }

  override suspend fun cachedPrefix(): EpisodeBytes? {
    lifetime.ensureActive()
    downloaded?.await()?.let {
      return it
    }
    val reader = cache ?: return null
    val stored = reader.find()?.takeIf { it.sourceHash == sourceHash } ?: return null
    val length =
      minOf(stored.storedBytes, stored.firstMissingChunk() * EpisodeChunkCache.CHUNK_SIZE)
    return if (length > 0) CachedPrefix(reader = reader, entry = stored, length = length) else null
  }

  override fun close() {
    lifetime.cancel()
  }

  private suspend fun cachedAt(position: Long, maxBytes: Int): ByteArray? {
    val stored = entry ?: return null
    val index = position / EpisodeChunkCache.CHUNK_SIZE
    if (stored.hasChunk(index)) {
      val bytes =
        cachedChunk?.takeIf { it.first == index }?.second
          ?: disk { it.read(entry = stored, chunk = index) }
      val offset = (position % EpisodeChunkCache.CHUNK_SIZE).toInt()
      if (bytes != null && offset < bytes.size) {
        cachedChunk = index to bytes
        return bytes.copyOfRange(
          fromIndex = offset,
          toIndex = offset + minOf(maxBytes, bytes.size - offset),
        )
      }
      stopGapFill()
      if (replaysUnversionedPrefix) {
        invalidateResumedEntry()
      }
      discardEntry()
      connect(0)
      return null
    }
    val offset = position - stagingStart
    if (offset !in 0 until staging.size) {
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
    val stored = disk { it.find() }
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
      if (canReplayOnOpen(stored)) {
        resumeCached(stored)
        return
      }
    }
    if (stored != null) {
      discardEntry()
    }
    connect(0)
  }

  private fun canReplayOnOpen(stored: EpisodeChunkCache.Entry): Boolean =
    stored.storedBytes > 0 && (stored.etag != null || hasContiguousPrefix(stored))

  private fun hasContiguousPrefix(stored: EpisodeChunkCache.Entry): Boolean =
    stored.storedBytes == stored.firstMissingChunk() * EpisodeChunkCache.CHUNK_SIZE

  private fun resumeCached(stored: EpisodeChunkCache.Entry) {
    resumedEntry = stored
    information =
      EpisodeByteInfo(
        length = stored.length,
        contentType = stored.contentType,
        supportsRanges = stored.etag != null,
      )
    if (stored.etag == null) {
      // The same response must supply the verified prefix and the remaining bytes.
      startPrefixVerification(stored = stored, trailing = ByteArray(0))
    } else {
      openTransfer(stored.firstMissingChunk() * EpisodeChunkCache.CHUNK_SIZE)
    }
  }

  private fun startPrefixVerification(stored: EpisodeChunkCache.Entry, trailing: ByteArray) {
    val upstream = openTransfer(0)
    val verifier = EpisodePrefixVerifier(checkNotNull(cache))
    prefixVerification = scope.async {
      val verified = verifier.verify(transfer = upstream, entry = stored, trailing = trailing)
      verified to (stored.storedBytes + trailing.size)
    }
  }

  private suspend fun continueVerifiedPrefix() {
    if (prefixVerification == null) {
      val stored = entry?.takeIf { hasContiguousPrefix(it) } ?: invalidateResumedEntry()
      val trailing =
        if (stagingStart == stored.storedBytes) staging.snapshot().toByteArray() else ByteArray(0)
      if (cursor > stored.storedBytes + trailing.size) {
        invalidateResumedEntry()
      }
      startPrefixVerification(stored = stored, trailing = trailing)
    }
    val (verified, position) =
      try {
        checkNotNull(prefixVerification).await()
      } catch (_: EpisodeRepresentationChangedException) {
        invalidateResumedEntry()
      }
    prefixVerification = null
    accept(response = verified, position = position)
  }

  private suspend fun connectForRead(position: Long) {
    if (replaysUnversionedPrefix) {
      if (headers == null) {
        continueVerifiedPrefix()
      }
      if (position < cursor) {
        invalidateResumedEntry()
      }
      return
    }
    val readAhead =
      if (information?.supportsRanges == true) 64 * 1024L else EpisodeChunkCache.CHUNK_SIZE
    // Align cacheable seeks so the whole target chunk can be reused.
    val start = if (writeCache && entry?.etag != null) chunkStart(position) else position
    if (
      headers == null || position < cursor || (start >= cursor && position - cursor >= readAhead)
    ) {
      connect(start)
    }
  }

  private suspend fun connect(position: Long) {
    val start = position.takeIf { it > 0 }
    val pending = transfer?.takeIf { headers == null && it.start == start }
    val response = (pending ?: openTransfer(position)).headers()
    val accepted =
      if (position > 0 && response.status != 200 && response.rangeStart != position) {
        openTransfer(0).headers()
      } else {
        response
      }
    if (accepted.status != 200 && (accepted.status != 206 || accepted.rangeStart == null)) {
      throw IOException("Episode request failed with HTTP ${accepted.status}.")
    }
    verifyResumedEntry(accepted)
    val stored = entry
    if (stored != null && shouldDiscard(stored = stored, response = accepted)) {
      discardEntry()
    }
    accept(accepted)
  }

  private suspend fun verifyResumedEntry(response: EpisodeTransfer.Headers) {
    val resumed = resumedEntry ?: return
    if (resumed.etag != response.etag || !resumed.acceptsLength(response.length)) {
      invalidateResumedEntry()
    }
  }

  private suspend fun invalidateResumedEntry(): Nothing {
    val failure = EpisodeRepresentationChangedException()
    discardEntry()
    throw failure
  }

  private fun shouldDiscard(
    stored: EpisodeChunkCache.Entry,
    response: EpisodeTransfer.Headers,
  ): Boolean =
    (stored.storedBytes > 0 || staging.size > 0) &&
      (stored.etag == null ||
        stored.etag != response.etag ||
        (stored.length != null && response.length != null && stored.length != response.length))

  private fun openTransfer(position: Long): EpisodeTransfer {
    stopTransfer()
    val next =
      EpisodeTransfer(
        scope = scope,
        client = http,
        source = source,
        start = position.takeIf { it > 0 },
      )
    transfer = next
    return next
  }

  private fun accept(response: EpisodeTransfer.Headers, position: Long = response.rangeStart ?: 0) {
    headers = response
    if (position != cursor) {
      staging.clear()
    }
    cursor = position
    val length = response.length ?: resumedEntry?.length
    information =
      EpisodeByteInfo(
        length = length,
        contentType = response.contentType ?: entry?.contentType,
        supportsRanges = response.supportsRanges && !replaysUnversionedPrefix,
      )
    if (writeCache && diskAvailable && entry == null) {
      entry =
        EpisodeChunkCache.Entry(
          sourceHash = sourceHash,
          contentType = response.contentType,
          length = length,
          etag = response.etag,
        )
    }
  }

  private suspend fun next(maxBytes: Int): ByteArray {
    var response = checkNotNull(headers)
    val length = information?.length
    if (length != null && cursor >= length) {
      val bytes = ByteArray(0)
      if (entry?.let { it.length == null } == true && cursor == length) {
        checkNotNull(transfer).requireEnd()
        save(offset = cursor, bytes = bytes, complete = true)
      }
      finish()
      return bytes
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
    val chunkRemaining = EpisodeChunkCache.CHUNK_SIZE - cursor % EpisodeChunkCache.CHUNK_SIZE
    val count =
      minOf(maxBytes.toLong(), end?.minus(cursor) ?: maxBytes.toLong(), chunkRemaining).toInt()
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
      if (cursor == end) {
        current.requireEnd()
      }
    }
    return bytes
  }

  private suspend fun EpisodeTransfer.requireEnd() {
    if (read(1).isNotEmpty()) {
      throw IOException("The episode response exceeded its advertised length.")
    }
  }

  private suspend fun save(offset: Long, bytes: ByteArray, complete: Boolean) {
    val stored = entry ?: return
    if (!writeCache || !diskAvailable || stored.complete || cursor == 0L) {
      return
    }
    val chunk = offset / EpisodeChunkCache.CHUNK_SIZE
    val start = chunkStart(offset)
    val completeLength = cursor.takeIf { complete }
    if (start != stagingStart) {
      staging.clear()
      stagingStart = start
    }
    if (stored.hasChunk(chunk) || offset - stagingStart != staging.size) {
      if (completeLength != null && stored.length == null) {
        persist(
          chunk = chunk,
          entry = stored,
          bytes = ByteArray(0),
          completeLength = completeLength,
        )
      }
      return
    }
    staging.write(bytes)
    if (staging.size == EpisodeChunkCache.CHUNK_SIZE || complete) {
      persist(
        chunk = chunk,
        entry = stored,
        bytes = staging.readByteArray(),
        completeLength = completeLength,
      )
    }
  }

  private suspend fun persist(
    chunk: Long,
    entry: EpisodeChunkCache.Entry,
    bytes: ByteArray,
    completeLength: Long?,
  ) {
    val updated = disk {
      it.write(chunk = chunk, entry = entry, bytes = bytes, completeLength = completeLength)
    }
    if (updated == null) {
      staging.clear()
      writeCache = false
    }
    this.entry = updated ?: entry.takeIf { it.storedBytes > 0 }
  }

  private fun chunkStart(position: Long): Long = position - position % EpisodeChunkCache.CHUNK_SIZE

  private suspend fun discardEntry() {
    val stored = entry
    if (stored != null) {
      disk { it.remove(expected = stored) }
    }
    staging.clear()
    cachedChunk = null
    entry = null
  }

  private fun finish() {
    information = information?.copy(length = cursor)
    stopTransfer()
    startGapFill()
  }

  private fun startGapFill() {
    val cache = cache ?: return
    val stored = entry ?: return
    if (
      !diskAvailable || !writeCache || stored.complete || stored.etag == null || gapFill != null
    ) {
      return
    }
    gapFill = scope.launch {
      try {
        EpisodeGapFill(cache = cache, http = http, source = source).fill(stored)
      } catch (failure: CancellationException) {
        throw failure
      } catch (_: Exception) {
        // Playback has the requested bytes even if background caching fails.
      }
    }
  }

  private suspend fun stopGapFill(): Boolean {
    val fill = gapFill ?: return false
    fill.cancelAndJoin()
    gapFill = null
    entry = disk { it.find() } ?: entry
    return true
  }

  private fun stopTransfer() {
    prefixVerification?.cancel()
    prefixVerification = null
    transfer?.close()
    transfer = null
    headers = null
  }

  private suspend inline fun <T> access(action: () -> T): T = lock.withLock {
    lifetime.ensureActive()
    representationFailure?.let { throw it }
    try {
      action()
    } catch (failure: Exception) {
      // A canceled receive can consume a network block before it reaches the reader.
      stopTransfer()
      // A paused stream can go offline after a download finishes. The player must open a fresh
      // decoder before switching to the new file, which may contain different ad inserts.
      val error =
        when {
          failure is CancellationException || failure is EpisodeRepresentationChangedException ->
            failure
          downloaded != null && downloaded.await() == null && openDownload() != null ->
            EpisodeRepresentationChangedException()
          else -> failure
        }
      if (error is EpisodeRepresentationChangedException) {
        representationFailure = error
      }
      throw error
    }
  }

  private suspend inline fun <T> disk(action: (EpisodeChunkCache.Reader) -> T): T? {
    val cache = cache ?: return null
    if (!diskAvailable) {
      return null
    }
    return try {
      action(cache)
    } catch (failure: CancellationException) {
      throw failure
    } catch (_: Exception) {
      diskAvailable = false
      null
    }
  }

  /** A complete download is also a locally scannable prefix. It owns no open file handles. */
  private inner class Download(private val file: DownloadedAudio) : EpisodeBytes {
    override suspend fun info(): EpisodeByteInfo =
      EpisodeByteInfo(
        length = file.byteCount,
        contentType = mediaType(),
        supportsRanges = true,
      )

    // AVFoundation needs a known type for extensionless URLs or it tries the remote enclosure.
    private suspend fun mediaType(): String? {
      val declared = file.contentType
      if (declared != null && declared != "application/octet-stream") {
        return declared
      }
      val prefix = read(position = 0, maxBytes = Mp3FrameHeader.ID3_HEADER_LENGTH)
      return when {
        prefix.size >= Mp3FrameHeader.HEADER_LENGTH && Mp3FrameHeader.read(prefix) != null ->
          "audio/mpeg"
        prefix.size >= Mp3FrameHeader.ID3_HEADER_LENGTH &&
          (Mp3FrameHeader.firstFrameOffset(prefix) ?: 0) > 0 -> "audio/mpeg"
        prefix.size >= 8 && prefix.decodeToString(startIndex = 4, endIndex = 8) == "ftyp" ->
          "audio/mp4"
        else -> declared
      }
    }

    override suspend fun read(position: Long, maxBytes: Int): ByteArray {
      require(position >= 0 && maxBytes > 0)
      if (position >= file.byteCount) {
        return ByteArray(0)
      }
      // A delete can race a seek. Reopen through the player's fresh-source retry instead of
      // splicing potentially different publisher bytes into this decoder session.
      val count = minOf(maxBytes.toLong(), file.byteCount - position).toInt()
      // The reader can close while a native transport is still waiting for I/O. Cancel a
      // pending read on either reader shutdown or cancellation of the requesting seek.
      val request =
        scope.async(start = CoroutineStart.UNDISPATCHED) {
          file.read(offset = position, maxBytes = count)
        }
      val bytes =
        try {
          request.await()
        } catch (failure: CancellationException) {
          throw failure
        } catch (_: Exception) {
          null
        } finally {
          request.cancel()
        }
      return bytes?.takeIf { it.isNotEmpty() } ?: throw EpisodeRepresentationChangedException()
    }

    override fun close() = Unit
  }

  private class CachedPrefix(
    private val reader: EpisodeChunkCache.Reader,
    private val entry: EpisodeChunkCache.Entry,
    private val length: Long,
  ) : EpisodeBytes {
    private var chunkIndex = -1L
    private var chunkBytes = ByteArray(0)

    override suspend fun info(): EpisodeByteInfo =
      EpisodeByteInfo(length = length, contentType = entry.contentType, supportsRanges = true)

    override suspend fun read(position: Long, maxBytes: Int): ByteArray {
      require(position >= 0 && maxBytes > 0)
      if (position >= length) {
        return ByteArray(0)
      }
      val index = position / EpisodeChunkCache.CHUNK_SIZE
      if (chunkIndex != index) {
        chunkBytes = reader.read(entry = entry, chunk = index) ?: return ByteArray(0)
        chunkIndex = index
      }
      val offset = (position % EpisodeChunkCache.CHUNK_SIZE).toInt()
      val count = minOf(maxBytes.toLong(), length - position, chunkBytes.size.toLong() - offset)
      return if (count > 0) {
        chunkBytes.copyOfRange(fromIndex = offset, toIndex = offset + count.toInt())
      } else {
        ByteArray(0)
      }
    }

    override fun close() = Unit
  }
}
