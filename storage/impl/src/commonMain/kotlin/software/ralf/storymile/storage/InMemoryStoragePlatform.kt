package software.ralf.storymile.storage

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.Buffer
import okio.FileNotFoundException
import okio.Path

/** Stores data in memory. Each instance starts empty. */
class InMemoryStoragePlatform : StoragePlatform() {
  private val preferences =
    MutableStateFlow<Map<PreferencesKey, InMemoryPreferencesDataStore>>(emptyMap())
  private val filesMutex = Mutex()
  private val buffers = mutableMapOf<FileKey, Buffer>()

  override fun databasePath(namespace: String, name: String): String? = null

  override suspend fun deleteNamespace(namespace: String) {
    filesMutex.withLock { buffers.keys.removeAll { it.namespace == namespace } }
    preferences.update { stores -> stores.filterKeys { it.namespace != namespace } }
  }

  override fun createPreferences(
    namespace: String,
    name: String,
    coroutineScope: CoroutineScope,
  ): DataStore<Preferences> {
    val key = PreferencesKey(namespace, name)
    return preferences
      .updateAndGet { stores ->
        if (key in stores) stores else stores + (key to InMemoryPreferencesDataStore())
      }
      .getValue(key)
  }

  internal override fun files(namespace: String, area: FileStorageArea): FileStorage =
    MemoryFiles(namespace = namespace, area = area, prefix = "")

  private inner class MemoryFiles(
    private val namespace: String,
    private val area: FileStorageArea,
    private val prefix: String,
  ) : FileStorage {
    override val path: Path? = null

    override fun directory(name: String): FileStorage =
      MemoryFiles(namespace = namespace, area = area, prefix = "$prefix$name/")

    override suspend fun names(): List<String> = filesMutex.withLock {
      buffers.keys
        .filter { contains(it) }
        .map { it.path.removePrefix(prefix) }
        .filterNot { '/' in it }
    }

    override suspend fun availableBytes(): Long? = null

    override suspend fun size(name: String): Long? = filesMutex.withLock {
      buffers[key(name)]?.size
    }

    override suspend fun read(name: String): ByteArray? = filesMutex.withLock {
      buffers[key(name)]?.copy()?.readByteArray()
    }

    override suspend fun read(name: String, offset: Long, maxBytes: Int): ByteArray? =
      filesMutex.withLock {
        val file = buffers[key(name)] ?: return@withLock null
        if (offset >= file.size) {
          return@withLock byteArrayOf()
        }
        // Copy only the requested range, leaving the stored bytes intact for future seeks.
        val chunk = Buffer()
        file.copyTo(
          out = chunk,
          offset = offset,
          byteCount = minOf(file.size - offset, maxBytes.toLong()),
        )
        chunk.readByteArray()
      }

    override suspend fun write(name: String, content: ByteArray) {
      filesMutex.withLock { buffers[key(name)] = Buffer().write(content) }
    }

    override suspend fun append(name: String, content: ByteArray) {
      filesMutex.withLock {
        buffers.getOrPut(key(name)) { Buffer() }.write(content)
      }
    }

    override suspend fun move(source: String, target: String) {
      filesMutex.withLock {
        buffers[key(target)] = buffers.remove(key(source)) ?: throw FileNotFoundException(source)
      }
    }

    override suspend fun delete(name: String) {
      filesMutex.withLock { buffers.remove(key(name)) }
    }

    override suspend fun deleteAll() {
      filesMutex.withLock { buffers.keys.removeAll { contains(it) } }
    }

    private fun key(name: String): FileKey =
      FileKey(namespace = namespace, area = area, path = prefix + name)

    private fun contains(key: FileKey): Boolean =
      key.namespace == namespace && key.area == area && key.path.startsWith(prefix)
  }

  private data class FileKey(val namespace: String, val area: FileStorageArea, val path: String)

  private data class PreferencesKey(val namespace: String, val name: String)
}
