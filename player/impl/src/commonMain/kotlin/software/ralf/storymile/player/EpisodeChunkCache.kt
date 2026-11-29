package software.ralf.storymile.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import software.ralf.storymile.storage.FileStorage

internal class EpisodeChunkCache(private val directory: FileStorage, private val byteLimit: Long) {
  private val lock = Mutex()
  private val selected = MutableStateFlow(Selection(key = null, previousKey = null))
  private var pruned: Selection? = null
  private var catalog: MutableMap<String, Entry>? = null

  fun select(key: String?): Selection = selected.updateAndGet { previous ->
    if (previous.key == key) previous else Selection(key = key, previousKey = previous.key)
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
  }

  class Selection(val key: String?, val previousKey: String?)

  inner class Reader(private val key: String, private val selection: Selection) {
    suspend fun find(): Entry? = access { entries -> entries[key] }

    suspend fun read(entry: Entry, chunk: Long): ByteArray? = access { entries ->
      if (entries[key] != entry) {
        return@access null
      }
      directory.directory(key).read(chunk.toString())
    }

    suspend fun append(entry: Entry, bytes: ByteArray, completeLength: Long?): Entry? =
      access { entries ->
        val current = entries[key]
        if (current != entry && (current != null || entry.storedBytes != 0L)) {
          return@access null
        }
        if (entry.storedBytes + bytes.size > byteLimit) {
          return@access null
        }
        if (current == null) {
          // Record the directory before writing chunks so a later selection can remove it.
          entries[key] = entry
          save(entries)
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
  )
}
