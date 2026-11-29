package software.ralf.storymile.player

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import software.ralf.storymile.storage.FileStorage

internal class EpisodeChunkCache(private val directory: FileStorage, private val byteLimit: Long) {
  private val lock = Mutex()
  private var catalog: LinkedHashMap<String, Entry>? = null

  suspend fun find(key: String): Entry? = lock.withLock {
    val entries = entries()
    entries.remove(key)?.also { entries[key] = it }
  }

  suspend fun read(key: String, entry: Entry, chunk: Long): ByteArray? = lock.withLock {
    if (entries()[key] != entry) {
      return@withLock null
    }
    directory.directory(key).read(chunk.toString())
  }

  suspend fun append(key: String, entry: Entry, bytes: ByteArray, completeLength: Long?): Entry? =
    lock.withLock {
      val entries = entries()
      val current = entries[key]
      if (current != entry && (current != null || entry.storedBytes != 0L)) {
        return@withLock null
      }
      if (entry.storedBytes + bytes.size > byteLimit) {
        return@withLock null
      }

      var used = entries.values.sumOf { it.storedBytes }
      while (used + bytes.size > byteLimit) {
        val oldest = entries.entries.first { it.key != key }
        directory.directory(oldest.key).deleteAll()
        used -= oldest.value.storedBytes
        entries.remove(oldest.key)
      }
      if (bytes.isNotEmpty()) {
        directory.directory(key).write((entry.storedBytes / CHUNK_SIZE).toString(), bytes)
      }
      val updated =
        entry.copy(
          storedBytes = entry.storedBytes + bytes.size,
          length = completeLength ?: entry.length,
          complete = completeLength != null,
        )
      entries[key] = updated
      save(entries)
      updated
    }

  suspend fun remove(key: String, expected: Entry) = lock.withLock {
    val entries = entries()
    if (entries[key] == expected) {
      directory.directory(key).deleteAll()
      entries.remove(key)
      save(entries)
    }
  }

  private suspend fun entries(): LinkedHashMap<String, Entry> {
    catalog?.let {
      return it
    }
    val bytes = directory.read("index.json")
    val entries =
      try {
        if (bytes == null) {
          linkedMapOf()
        } else {
          LinkedHashMap(Json.decodeFromString<Map<String, Entry>>(bytes.decodeToString()))
        }
      } catch (_: SerializationException) {
        directory.deleteAll()
        linkedMapOf()
      }
    catalog = entries
    return entries
  }

  private suspend fun save(entries: Map<String, Entry>) {
    directory.write(name = "index.json", content = Json.encodeToString(entries).encodeToByteArray())
  }

  companion object {
    const val CHUNK_SIZE = 512 * 1024L
  }

  @Serializable
  data class Entry(
    val sourceHash: String,
    val contentType: String?,
    val length: Long?,
    val etag: String?,
    val storedBytes: Long = 0,
    val complete: Boolean = false,
  )
}
