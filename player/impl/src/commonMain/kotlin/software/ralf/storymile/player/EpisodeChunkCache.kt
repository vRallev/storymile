package software.ralf.storymile.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.storage.FileStorage

internal class EpisodeChunkCache(private val directory: FileStorage, private val byteLimit: Long) {
  private val lock = Mutex()
  private val selected = MutableStateFlow(Selection(key = null, previousKey = null))
  private var pruned: Selection? = null
  private var catalog: MutableMap<String, Entry>? = null

  fun select(key: String?, episode: EpisodeKey?): Selection = selected.updateAndGet { previous ->
    if (previous.key == key && previous.episode == episode) {
      previous
    } else {
      Selection(key = key, previousKey = previous.key?.takeUnless { it == key }, episode = episode)
    }
  }

  fun reader(key: String): Reader? =
    selected.value.takeIf { it.key == key }?.let { Reader(key = key, selection = it) }

  suspend fun retain(selection: Selection) {
    lock.withLock { prune(selection) }
  }

  private suspend fun prune(selection: Selection): MutableMap<String, Entry> {
    val entries = entries()
    if (pruned === selection) {
      return entries
    }
    val obsolete = entries.keys.filter { it != selection.key }
    val directories = (obsolete + listOfNotNull(selection.previousKey)).toSet()
    for (key in directories) {
      directory.directory(key).deleteAll()
    }
    if (obsolete.isNotEmpty()) {
      entries.keys.removeAll(obsolete.toSet())
      save(entries)
    }
    pruned = selection
    return entries
  }

  private suspend fun entries(): MutableMap<String, Entry> {
    catalog?.let {
      return it
    }
    val bytes = directory.read("index.json")
    val entries =
      try {
        if (bytes == null) {
          directory.deleteAll()
          mutableMapOf()
        } else {
          Json.decodeFromString<Map<String, Entry>>(bytes.decodeToString()).toMutableMap()
        }
      } catch (_: SerializationException) {
        directory.deleteAll()
        mutableMapOf()
      }
    catalog = entries
    return entries
  }

  private suspend fun save(entries: Map<String, Entry>) {
    directory.write(name = "index.json", content = Json.encodeToString(entries).encodeToByteArray())
  }

  companion object {
    const val CHUNK_SIZE = 512 * 1024L

    private fun chunkCount(length: Long): Long =
      length / CHUNK_SIZE + if (length % CHUNK_SIZE == 0L) 0 else 1
  }

  /** Keeps the download identity in memory with the exact selection handed to each reader. */
  class Selection(val key: String?, val previousKey: String?, val episode: EpisodeKey? = null)

  inner class Reader(private val key: String, private val selection: Selection) {
    val episode: EpisodeKey? = selection.episode

    suspend fun find(): Entry? = access { entries -> entries[key] }

    fun canStoreComplete(length: Long): Boolean = length in 0L..byteLimit

    suspend fun read(entry: Entry, chunk: Long): ByteArray? = access { entries ->
      val current = entries[key] ?: return@access null
      if (!current.hasChunk(chunk) || (current != entry && !entry.matchesRepresentation(current))) {
        return@access null
      }
      directory.directory(key).read(chunk.toString())
    }

    suspend fun write(
      chunk: Long,
      entry: Entry,
      bytes: ByteArray,
      completeLength: Long? = null,
    ): Entry? = access { entries ->
      val current = entries[key]
      if (current != entry && (current != null || entry.storedBytes != 0L)) {
        return@access null
      }
      val updated =
        entry.withWrite(
          chunk = chunk,
          byteCount = bytes.size,
          completeLength = completeLength,
          byteLimit = byteLimit,
        ) ?: return@access null
      if (updated.storedBytes > entry.storedBytes) {
        if (current == null) {
          // Record the directory before writing chunks so a later selection can remove it.
          entries[key] = entry
          save(entries)
        }
        directory.directory(key).write(name = chunk.toString(), content = bytes)
      }
      if (updated != current) {
        entries[key] = updated
        save(entries)
      }
      updated
    }

    suspend fun remove(expected: Entry) {
      access { entries ->
        if (entries[key] == expected) {
          directory.directory(key).deleteAll()
          entries.remove(key)
          save(entries)
        }
      }
    }

    private suspend inline fun <T> access(action: (MutableMap<String, Entry>) -> T): T? =
      lock.withLock {
        if (selected.value !== selection) {
          return@withLock null
        }
        action(prune(selection))
      }
  }

  @Serializable
  data class Entry(
    val sourceHash: String,
    val contentType: String?,
    val length: Long?,
    val etag: String?,
    val storedBytes: Long = 0,
    val complete: Boolean = false,
    // A null chunk set represents a contiguous prefix, including in older indexes.
    private val chunks: Set<Long>? = null,
  ) {
    fun matchesRepresentation(other: Entry): Boolean =
      etag != null && etag == other.etag && sourceHash == other.sourceHash && length == other.length

    fun acceptsLength(responseLength: Long?): Boolean =
      responseLength == null ||
        (responseLength >= storedBytes && (length == null || length == responseLength))

    fun hasChunk(index: Long): Boolean =
      chunks?.contains(index) ?: (index in 0L until chunkCount(storedBytes))

    fun firstMissingChunk(): Long {
      val cached = chunks ?: return chunkCount(storedBytes)
      var index = 0L
      while (index in cached) {
        index++
      }
      return index
    }

    fun missingChunkEnd(firstChunk: Long): Long {
      val end = chunkCount(checkNotNull(length))
      val nextCached = chunks?.filter { it >= firstChunk }?.minOrNull()
      return minOf(end, nextCached ?: end)
    }

    fun withWrite(chunk: Long, byteCount: Int, completeLength: Long?, byteLimit: Long): Entry? {
      if (
        storedBytes !in 0L..byteLimit ||
          (completeLength != null && length != null && completeLength != length)
      ) {
        return null
      }
      val updatedLength = completeLength ?: length
      if (!isValidWrite(chunk = chunk, byteCount = byteCount, length = updatedLength)) {
        return null
      }
      val additionalBytes = if (hasChunk(chunk)) 0L else byteCount.toLong()
      if (additionalBytes > byteLimit - storedBytes) {
        return null
      }
      val updated =
        copy(
          length = updatedLength,
          storedBytes = storedBytes + additionalBytes,
          chunks =
            when {
              additionalBytes == 0L -> chunks
              chunks != null -> chunks + chunk
              chunk == chunkCount(storedBytes) -> null
              // Seeking beyond the prefix creates a gap. Record the exact covered chunks.
              else -> (0L until chunkCount(storedBytes)).toMutableSet().apply { add(chunk) }
            },
        )
      return updated.copy(complete = updated.hasCompleteCoverage())
    }

    private fun isValidWrite(chunk: Long, byteCount: Int, length: Long?): Boolean {
      if (chunk !in 0L..(Long.MAX_VALUE / CHUNK_SIZE) || (length != null && length < 0)) {
        return false
      }
      val chunkLength =
        length?.let { (it - chunk * CHUNK_SIZE).coerceIn(0L, CHUNK_SIZE) } ?: CHUNK_SIZE
      return byteCount == 0 || byteCount.toLong() == chunkLength
    }

    private fun hasCompleteCoverage(): Boolean =
      length != null && storedBytes == length && firstMissingChunk() == chunkCount(length)
  }
}
