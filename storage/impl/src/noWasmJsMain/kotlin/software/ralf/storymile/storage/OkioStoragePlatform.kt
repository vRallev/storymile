package software.ralf.storymile.storage

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import kotlin.random.Random
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okio.FileMetadata
import okio.FileNotFoundException
import okio.FileSystem
import okio.Path
import okio.buffer
import okio.use

/**
 * Keeps namespaces separate in [rootDirectory] and [cacheDirectory].
 *
 * File replacement uses [FileSystem.atomicMove]. On FAT and NTFS, replacement can have a gap
 * between deleting the old file and moving the new file.
 */
abstract class OkioStoragePlatform(
  private val fileSystem: FileSystem,
  private val ioDispatcher: CoroutineDispatcher,
) : StoragePlatform() {
  /** Returns an absolute directory reserved for Storymile storage. */
  protected abstract fun rootDirectory(): Path

  /** Returns an absolute cache directory reserved for Storymile. */
  protected abstract fun cacheDirectory(): Path

  /** Returns the root for files excluded from mobile backups. */
  protected open fun noBackupDirectory(): Path = rootDirectory()

  /** Excludes this directory on platforms that use a backup attribute. */
  protected open fun excludeFromBackup(directory: Path) {}

  /** Queries the volume containing [directory] on the I/O dispatcher. */
  protected open fun availableBytes(directory: Path): Long? = null

  internal final override fun files(namespace: String, area: FileStorageArea): FileStorage =
    DiskFiles(namespace = namespace, area = area, segments = emptyList())

  internal final override fun databasePath(namespace: String, name: String): String =
    requireNotNull(
        storageFile(namespace = namespace, area = "databases", name = "$name.db"),
      )
      .toString()

  internal final override suspend fun deleteNamespace(namespace: String) {
    withContext(ioDispatcher) {
      for (root in listOf(rootDirectory(), cacheDirectory(), noBackupDirectory()).distinct()) {
        check(root.isAbsolute) { "Storage root must be absolute." }
        if (ensureDirectory(root, create = false)) {
          deleteTree(root / namespace)
        }
      }
    }
  }

  internal final override fun createPreferences(
    namespace: String,
    name: String,
    coroutineScope: CoroutineScope,
  ): DataStore<Preferences> {
    return PreferenceDataStoreFactory.createWithPath(
      scope = CoroutineScope(coroutineScope.coroutineContext + ioDispatcher),
      produceFile = {
        requireNotNull(
          storageFile(namespace = namespace, area = "preferences", name = "$name.preferences_pb"),
        )
      },
    )
  }

  private suspend fun deleteTree(path: Path) {
    currentCoroutineContext().ensureActive()
    val metadata = fileSystem.metadataOrNull(path) ?: return
    if (metadata.symlinkTarget == null && metadata.isDirectory) {
      for (entry in fileSystem.list(path)) {
        deleteTree(entry)
      }
    }
    currentCoroutineContext().ensureActive()
    fileSystem.delete(path)
  }

  private fun storageFile(
    namespace: String,
    area: String,
    name: String,
  ): Path? {
    val directory =
      storageDirectory(
        namespace = namespace,
        area = area,
        segments = emptyList(),
        create = true,
        root = rootDirectory(),
      ) ?: return null
    return checkedFile(directory / name, create = true)
  }

  private fun checkedFile(path: Path, create: Boolean): Path? = path.takeIf {
    checkedFileMetadata(it) != null || create
  }

  /** Return the same metadata that established this path is safe to read. */
  private fun checkedFileMetadata(path: Path): FileMetadata? {
    val metadata = fileSystem.metadataOrNull(path) ?: return null
    check(metadata.symlinkTarget == null && metadata.isRegularFile) {
      "Storage path must be a regular file: $path"
    }
    return metadata
  }

  private fun storageDirectory(
    namespace: String,
    area: String,
    segments: List<String>,
    create: Boolean,
    root: Path,
  ): Path? {
    check(root.isAbsolute) { "Storage root must be absolute." }
    if (!ensureDirectory(root, create, createParents = true)) {
      return null
    }
    val namespaceDirectory = root / namespace
    if (!ensureDirectory(namespaceDirectory, create)) {
      return null
    }
    val areaDirectory = namespaceDirectory / area
    if (!ensureDirectory(areaDirectory, create)) {
      return null
    }
    var directory = areaDirectory
    for (segment in segments) {
      directory /= segment
      if (!ensureDirectory(directory, create)) {
        return null
      }
    }
    return directory
  }

  private fun rootFor(area: FileStorageArea): Path =
    when (area) {
      FileStorageArea.Files -> rootDirectory()
      FileStorageArea.NoBackup -> noBackupDirectory()
      FileStorageArea.Cache -> cacheDirectory()
    }

  private fun ensureDirectory(
    path: Path,
    create: Boolean,
    createParents: Boolean = false,
  ): Boolean {
    val metadata = fileSystem.metadataOrNull(path)
    if (metadata != null) {
      check(metadata.symlinkTarget == null && metadata.isDirectory) {
        "Storage path must be a directory: $path"
      }
      return true
    }
    if (!create) {
      return false
    }
    if (createParents) {
      fileSystem.createDirectories(path)
    } else {
      fileSystem.createDirectory(path)
    }
    return true
  }

  private inner class DiskFiles(
    private val namespace: String,
    private val area: FileStorageArea,
    private val segments: List<String>,
  ) : FileStorage {
    override val path: Path by lazy { checkNotNull(directoryPath(create = true)) }

    override fun directory(name: String): FileStorage =
      DiskFiles(namespace = namespace, area = area, segments = segments + name)

    override suspend fun read(name: String): ByteArray? =
      withContext(ioDispatcher) {
        val path = file(name, create = false) ?: return@withContext null
        val source =
          try {
            fileSystem.source(path)
          } catch (exception: FileNotFoundException) {
            if (fileSystem.metadataOrNull(path) == null) {
              return@withContext null
            }
            throw exception
          }
        source.buffer().use { it.readByteArray() }
      }

    override suspend fun write(name: String, content: ByteArray) {
      withContext(ioDispatcher) {
        val path = checkNotNull(file(name, create = true))
        val temporaryPath =
          requireNotNull(path.parent) / ".${Random.nextLong().toULong().toString(16)}.tmp"
        val sink = fileSystem.sink(temporaryPath, mustCreate = true)
        try {
          sink.buffer().use { it.write(content) }
          coroutineContext.ensureActive()
          fileSystem.atomicMove(source = temporaryPath, target = path)
        } finally {
          fileSystem.delete(temporaryPath)
        }
      }
    }

    override suspend fun names(): List<String> =
      withContext(ioDispatcher) {
        val directory = directoryPath(create = false) ?: return@withContext emptyList()
        fileSystem.list(directory).mapNotNull { entry ->
          val metadata = fileSystem.metadataOrNull(entry)
          entry.name.takeIf { metadata?.isRegularFile == true && metadata.symlinkTarget == null }
        }
      }

    override suspend fun availableBytes(): Long? =
      withContext(ioDispatcher) {
        availableBytes(checkNotNull(directoryPath(create = true)))
      }

    override suspend fun size(name: String): Long? =
      withContext(ioDispatcher) { metadata(name)?.size }

    override suspend fun lastModified(name: String): Instant? =
      withContext(ioDispatcher) {
        metadata(name)?.lastModifiedAtMillis?.let { Instant.fromEpochMilliseconds(it) }
      }

    override suspend fun read(name: String, offset: Long, maxBytes: Int): ByteArray? =
      withContext(ioDispatcher) {
        val path = file(name, create = false) ?: return@withContext null
        fileSystem.openReadOnly(path).use { handle ->
          val count = minOf(handle.size() - offset, maxBytes.toLong())
          if (count <= 0) {
            byteArrayOf()
          } else {
            handle.source(offset).buffer().use { it.readByteArray(count) }
          }
        }
      }

    override suspend fun append(name: String, content: ByteArray) {
      withContext(ioDispatcher) {
        val path = checkNotNull(file(name, create = true))
        fileSystem.appendingSink(path).buffer().use { it.write(content) }
      }
    }

    override suspend fun move(source: String, target: String) {
      withContext(ioDispatcher) {
        val from = file(source, create = false) ?: throw FileNotFoundException(source)
        val to = checkNotNull(file(target, create = true))
        coroutineContext.ensureActive()
        fileSystem.atomicMove(source = from, target = to)
      }
    }

    override suspend fun delete(name: String) {
      withContext(ioDispatcher) {
        val path = file(name, create = false) ?: return@withContext
        coroutineContext.ensureActive()
        fileSystem.delete(path)
      }
    }

    override suspend fun deleteAll() {
      withContext(ioDispatcher) {
        val directory = directoryPath(create = false) ?: return@withContext
        for (entry in fileSystem.list(directory)) {
          deleteTree(entry)
        }
      }
    }

    private fun file(name: String, create: Boolean): Path? {
      val directory = directoryPath(create) ?: return null
      return checkedFile(directory / name, create)
    }

    private fun metadata(name: String): FileMetadata? {
      val directory = directoryPath(create = false) ?: return null
      return checkedFileMetadata(directory / name)
    }

    private fun directoryPath(create: Boolean): Path? {
      val path =
        storageDirectory(
          namespace = namespace,
          area = area.directoryName,
          segments = segments,
          create = create,
          root = rootFor(area),
        ) ?: return null
      if (create && area == FileStorageArea.NoBackup) {
        excludeFromBackup(path)
      }
      return path
    }
  }
}
