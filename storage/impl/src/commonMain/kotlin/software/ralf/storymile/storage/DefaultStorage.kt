package software.ralf.storymile.storage

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.ByteString.Companion.encodeUtf8
import okio.Path
import software.ralf.storymile.util.runChildOperation

/**
 * Scope-owned implementation used by [Storage.Factory].
 *
 * Construction claims the namespace. File and preference operations wait for canceled owners to
 * finish, including DataStore cleanup.
 *
 * The common and numbered user namespaces use readable names. UTF-8 hex encoding preserves other
 * namespaces and names on case-insensitive filesystems. Directory handles encode single path
 * segments and share the same owner. Durable files and cache files use separate roots. One mutex
 * serializes file operations across handles and areas, so an earlier write cannot finish after a
 * directory is cleared.
 *
 * Named DataStores are cached. Operations retain the caller's transaction context. Canceling the
 * caller or [coroutineScope] cancels the operation. Failures reach the caller. Scope cancellation
 * preserves saved data.
 */
class DefaultStorage(
  namespace: String,
  private val coroutineScope: CoroutineScope,
  private val platform: StoragePlatform,
) : Storage {
  init {
    require(namespace.matches(namePattern)) {
      "Storage namespace must contain only letters, digits, underscores, and hyphens."
    }
  }

  private val storageNamespace =
    if (namespace == "common" || namespace.matches(userNamespacePattern)) {
      namespace
    } else {
      namespace.encodeUtf8().hex()
    }
  private val previousOwners =
    platform.namespaceOwners.claim(
      key = storageNamespace,
      owner = coroutineScope.coroutineContext.job,
    )
  private val filesMutex = Mutex()
  private val stores = MutableStateFlow<Map<String, DataStore<Preferences>>>(emptyMap())

  override val files: FileStorage = DirectoryFileStorage(FileStorageArea.Files, "")
  override val cache: FileStorage = DirectoryFileStorage(FileStorageArea.Cache, "")
  override val largeFiles: LargeFileStorage? =
    platform.largeFiles(storageNamespace)?.let { GuardedLargeFiles(it) }

  override fun preferences(name: String): DataStore<Preferences> {
    coroutineScope.ensureActive()
    require(name.matches(namePattern)) {
      "Preferences name must contain only letters, digits, underscores, and hyphens."
    }
    return stores
      .updateAndGet { stores ->
        if (name in stores) stores else stores + (name to GuardedDataStore(name))
      }
      .getValue(name)
  }

  override fun databasePath(name: String): String? {
    coroutineScope.ensureActive()
    require(name.matches(namePattern)) {
      "Database name must contain only letters, digits, underscores, and hyphens."
    }
    return platform.databasePath(namespace = storageNamespace, name = name.encodeUtf8().hex())
  }

  private suspend fun <T> operation(block: suspend () -> T): T = coroutineScope.runChildOperation {
    previousOwners.forEach { it.join() }
    block()
  }

  private fun requireFileName(name: String) {
    require(name.isNotBlank() && name != "." && name != "..") {
      "File name must not be blank or dot."
    }
    require(name.none { it == '/' || it == '\\' || it == '\u0000' || it == ':' }) {
      "File name must not contain path separators, null characters, or a drive prefix."
    }
  }

  private companion object {
    val namePattern = Regex("[A-Za-z0-9_-]+")
    val userNamespacePattern = Regex("user-[0-9]{5}")
  }

  @SingleIn(AppScope::class)
  @ContributesBinding(AppScope::class, binding = binding<Storage.Factory>())
  class Factory(
    private val platform: StoragePlatform,
  ) : Storage.Factory {
    override fun create(
      namespace: String,
      coroutineScope: CoroutineScope,
      mustBePersistent: Boolean,
    ): Storage =
      DefaultStorage(namespace = namespace, coroutineScope = coroutineScope, platform = platform)

    override suspend fun delete(namespace: String) = coroutineScope {
      require(namespace.matches(userNamespacePattern)) { "Only user namespaces can be deleted." }
      platform.namespaceOwners.claim(key = namespace, owner = coroutineContext.job).forEach {
        it.join()
      }
      platform.deleteNamespace(namespace)
    }
  }

  private inner class DirectoryFileStorage(
    private val area: FileStorageArea,
    private val relativePath: String,
  ) : FileStorage {
    override val path: Path? by lazy {
      platform.directoryPath(namespace = storageNamespace, area = area, path = relativePath)
    }

    override fun directory(name: String): FileStorage {
      coroutineScope.ensureActive()
      return DirectoryFileStorage(area, resolve(name))
    }

    override suspend fun read(name: String): ByteArray? = operation {
      filesMutex.withLock { platform.readFile(storageNamespace, area, resolve(name)) }
    }

    override suspend fun write(name: String, content: ByteArray) = operation {
      filesMutex.withLock { platform.writeFile(storageNamespace, area, resolve(name), content) }
    }

    override suspend fun delete(name: String) = operation {
      filesMutex.withLock { platform.deleteFile(storageNamespace, area, resolve(name)) }
    }

    override suspend fun deleteAll() = operation {
      filesMutex.withLock { platform.deleteAllFiles(storageNamespace, area, relativePath) }
    }

    private fun resolve(name: String): String {
      requireFileName(name)
      val encodedName = name.encodeUtf8().hex()
      return if (relativePath.isEmpty()) encodedName else "$relativePath/$encodedName"
    }
  }

  private inner class GuardedLargeFiles(private val delegate: LargeFileStorage) : LargeFileStorage {
    override fun directory(name: String): LargeFileStorage {
      coroutineScope.ensureActive()
      requireFileName(name)
      return GuardedLargeFiles(delegate.directory(name))
    }

    override suspend fun names(): List<String> = access { delegate.names() }

    override suspend fun availableBytes(): Long? = access { delegate.availableBytes() }

    override suspend fun size(name: String): Long? = access {
      requireFileName(name)
      delegate.size(name)
    }

    override suspend fun read(name: String, offset: Long, maxBytes: Int): ByteArray? = access {
      requireFileName(name)
      require(offset >= 0 && maxBytes > 0)
      delegate.read(name, offset, maxBytes)
    }

    override suspend fun append(name: String, content: ByteArray) = access {
      requireFileName(name)
      delegate.append(name, content)
    }

    override suspend fun move(source: String, target: String) = access {
      requireFileName(source)
      requireFileName(target)
      delegate.move(source = source, target = target)
    }

    override suspend fun delete(name: String) = access {
      requireFileName(name)
      delegate.delete(name)
    }

    private suspend fun <T> access(block: suspend () -> T): T = operation {
      filesMutex.withLock { block() }
    }
  }

  private inner class GuardedDataStore(name: String) : DataStore<Preferences> {
    private val delegate by lazy {
      platform.createPreferences(storageNamespace, name.encodeUtf8().hex(), coroutineScope)
    }

    override val data: Flow<Preferences> = channelFlow {
      operation { delegate.data.collect { send(it) } }
    }

    override suspend fun updateData(
      transform: suspend (t: Preferences) -> Preferences,
    ): Preferences = operation { delegate.updateData(transform) }
  }
}
