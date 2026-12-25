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

/** Stores data in memory. Each instance starts empty. */
class InMemoryStoragePlatform : StoragePlatform() {
  private val preferences =
    MutableStateFlow<Map<PreferencesKey, InMemoryPreferencesDataStore>>(emptyMap())
  private val filesMutex = Mutex()
  private val files = mutableMapOf<FileKey, ByteArray>()
  private val largeFiles = mutableMapOf<String, MutableMap<String, Buffer>>()

  override fun databasePath(namespace: String, name: String): String? = null

  override suspend fun deleteNamespace(namespace: String) {
    filesMutex.withLock {
      files.keys.removeAll { it.namespace == namespace }
      largeFiles.remove(namespace)
    }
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

  override suspend fun readFile(
    namespace: String,
    area: FileStorageArea,
    name: String,
  ): ByteArray? = filesMutex.withLock { files[FileKey(namespace, area, name)]?.copyOf() }

  override suspend fun writeFile(
    namespace: String,
    area: FileStorageArea,
    name: String,
    content: ByteArray,
  ) {
    filesMutex.withLock { files[FileKey(namespace, area, name)] = content.copyOf() }
  }

  override suspend fun deleteFile(namespace: String, area: FileStorageArea, name: String) {
    filesMutex.withLock { files.remove(FileKey(namespace, area, name)) }
  }

  override suspend fun deleteAllFiles(namespace: String, area: FileStorageArea, path: String) {
    filesMutex.withLock {
      files.keys.removeAll { key ->
        key.namespace == namespace &&
          key.area == area &&
          (path.isEmpty() || key.path.startsWith("$path/"))
      }
    }
  }

  override fun largeFiles(namespace: String): LargeFileStorage =
    MemoryFiles(namespace = namespace, prefix = "")

  private inner class MemoryFiles(private val namespace: String, private val prefix: String) :
    LargeFileStorage {
    override fun directory(name: String): LargeFileStorage =
      MemoryFiles(namespace = namespace, prefix = "$prefix$name/")

    override suspend fun names(): List<String> = filesMutex.withLock {
      largeFiles[namespace]
        ?.keys
        .orEmpty()
        .filter { it.startsWith(prefix) }
        .map { it.removePrefix(prefix) }
        .filterNot { '/' in it }
    }

    override suspend fun availableBytes(): Long? = null

    override suspend fun size(name: String): Long? = filesMutex.withLock {
      largeFiles[namespace]?.get(prefix + name)?.size
    }

    override suspend fun read(name: String, offset: Long, maxBytes: Int): ByteArray? =
      filesMutex.withLock {
        val file = largeFiles[namespace]?.get(prefix + name) ?: return@withLock null
        if (offset >= file.size) {
          return@withLock byteArrayOf()
        }
        val chunk = Buffer()
        file.copyTo(
          out = chunk,
          offset = offset,
          byteCount = minOf(file.size - offset, maxBytes.toLong()),
        )
        chunk.readByteArray()
      }

    override suspend fun append(name: String, content: ByteArray) {
      filesMutex.withLock {
        val directory = largeFiles.getOrPut(namespace) { mutableMapOf() }
        directory.getOrPut(prefix + name) { Buffer() }.write(content)
      }
    }

    override suspend fun move(source: String, target: String) {
      filesMutex.withLock {
        val directory = largeFiles[namespace] ?: throw FileNotFoundException(source)
        directory[prefix + target] =
          directory.remove(prefix + source) ?: throw FileNotFoundException(source)
      }
    }

    override suspend fun delete(name: String) {
      filesMutex.withLock { largeFiles[namespace]?.remove(prefix + name) }
    }
  }

  private data class FileKey(val namespace: String, val area: FileStorageArea, val path: String)

  private data class PreferencesKey(val namespace: String, val name: String)
}
