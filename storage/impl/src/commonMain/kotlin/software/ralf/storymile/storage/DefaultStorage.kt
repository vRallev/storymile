package software.ralf.storymile.storage

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlin.time.Instant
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
import okio.ByteString.Companion.decodeHex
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

  override val files: FileStorage = directory(FileStorageArea.Files)
  override val noBackupFiles: FileStorage = directory(FileStorageArea.NoBackup)
  override val cache: FileStorage = directory(FileStorageArea.Cache)

  private fun directory(area: FileStorageArea): FileStorage =
    DirectoryFileStorage(platform.files(storageNamespace, area))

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

  private fun encodedName(name: String): String {
    require(name.isNotBlank() && name != "." && name != "..") {
      "File name must not be blank or dot."
    }
    require(name.none { it == '/' || it == '\\' || it == '\u0000' || it == ':' }) {
      "File name must not contain path separators, null characters, or a drive prefix."
    }
    return name.encodeUtf8().hex()
  }

  // Other libraries can use path directly. Only return names that refer back to the same file.
  private fun decodedName(encoded: String): String? {
    if (encoded.length % 2 != 0 || encoded.any { it !in "0123456789abcdef" }) {
      return null
    }
    val name = encoded.decodeHex().utf8()
    return try {
      name.takeIf { encodedName(it) == encoded }
    } catch (_: IllegalArgumentException) {
      null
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

  /** All handles share the same namespace, cancellation checks, and file lock. */
  private inner class DirectoryFileStorage(private val delegate: FileStorage) : FileStorage {
    override val path: Path?
      get() = delegate.path

    override fun filePath(name: String): Path? {
      coroutineScope.ensureActive()
      val encoded = encodedName(name)
      return path?.div(encoded)
    }

    override fun directory(name: String): FileStorage {
      coroutineScope.ensureActive()
      return DirectoryFileStorage(delegate.directory(encodedName(name)))
    }

    override suspend fun read(name: String): ByteArray? = access {
      delegate.read(encodedName(name))
    }

    override suspend fun write(name: String, content: ByteArray) = access {
      delegate.write(encodedName(name), content)
    }

    override suspend fun names(): List<String> = access {
      delegate.names().mapNotNull { decodedName(it) }
    }

    override suspend fun availableBytes(): Long? = access { delegate.availableBytes() }

    override suspend fun size(name: String): Long? = access { delegate.size(encodedName(name)) }

    override suspend fun lastModified(name: String): Instant? = access {
      delegate.lastModified(encodedName(name))
    }

    override suspend fun read(name: String, offset: Long, maxBytes: Int): ByteArray? = access {
      require(offset >= 0 && maxBytes > 0)
      delegate.read(encodedName(name), offset, maxBytes)
    }

    override suspend fun append(name: String, content: ByteArray) = access {
      delegate.append(encodedName(name), content)
    }

    override suspend fun move(source: String, target: String) = access {
      delegate.move(source = encodedName(source), target = encodedName(target))
    }

    override suspend fun delete(name: String) = access { delegate.delete(encodedName(name)) }

    override suspend fun deleteAll() = access { delegate.deleteAll() }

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
