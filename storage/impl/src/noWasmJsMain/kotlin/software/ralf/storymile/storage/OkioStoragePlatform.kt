package software.ralf.storymile.storage

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import kotlin.random.Random
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.encodeUtf8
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

  /** Platforms with a separate backup-excluded root can place large files there. */
  protected open fun largeFileDirectory(): Path = rootDirectory()

  /** Called on the I/O dispatcher before writing large files. */
  protected open fun excludeFromBackup(directory: Path) {}

  /** Queries the volume containing [directory] on the I/O dispatcher. */
  protected open fun availableBytes(directory: Path): Long? = null

  internal final override fun largeFiles(namespace: String): LargeFileStorage =
    DiskLargeFiles(namespace, emptyList())

  internal final override fun directoryPath(
    namespace: String,
    area: FileStorageArea,
    path: String,
  ): Path =
    requireNotNull(
      storageDirectory(
        namespace = namespace,
        area = area.directoryName,
        segments = if (path.isEmpty()) emptyList() else path.split('/'),
        create = true,
        root = rootFor(area),
      ),
    )

  internal final override fun databasePath(namespace: String, name: String): String =
    requireNotNull(
        storageFile(namespace = namespace, area = "databases", name = "$name.db", create = true),
      )
      .toString()

  internal final override suspend fun deleteNamespace(namespace: String) {
    withContext(ioDispatcher) {
      for (root in listOf(rootDirectory(), cacheDirectory(), largeFileDirectory()).distinct()) {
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
        requireNotNull(storageFile(namespace, "preferences", "$name.preferences_pb", create = true))
      },
    )
  }

  internal final override suspend fun readFile(
    namespace: String,
    area: FileStorageArea,
    name: String,
  ): ByteArray? {
    return withContext(ioDispatcher) {
      val path = storageFile(namespace, area, name, create = false) ?: return@withContext null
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
  }

  internal final override suspend fun writeFile(
    namespace: String,
    area: FileStorageArea,
    name: String,
    content: ByteArray,
  ) {
    withContext(ioDispatcher) {
      val path = requireNotNull(storageFile(namespace, area, name, create = true))
      val temporaryPath =
        requireNotNull(path.parent) / ".${Random.nextLong().toULong().toString(16)}.tmp"
      val sink = fileSystem.sink(temporaryPath, mustCreate = true)
      try {
        sink.buffer().use { it.write(content) }
        coroutineContext.ensureActive()
        fileSystem.atomicMove(temporaryPath, path)
      } finally {
        fileSystem.delete(temporaryPath)
      }
    }
  }

  internal final override suspend fun deleteFile(
    namespace: String,
    area: FileStorageArea,
    name: String,
  ) {
    withContext(ioDispatcher) {
      val path = storageFile(namespace, area, name, create = false) ?: return@withContext
      coroutineContext.ensureActive()
      fileSystem.delete(path)
    }
  }

  internal final override suspend fun deleteAllFiles(
    namespace: String,
    area: FileStorageArea,
    path: String,
  ) {
    withContext(ioDispatcher) {
      val segments = if (path.isEmpty()) emptyList() else path.split('/')
      val directory =
        storageDirectory(namespace, area.directoryName, segments, create = false, rootFor(area))
          ?: return@withContext
      for (entry in fileSystem.list(directory)) {
        deleteTree(entry)
      }
    }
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
    area: FileStorageArea,
    name: String,
    create: Boolean,
  ): Path? {
    return storageFile(namespace, area.directoryName, name, create, rootFor(area))
  }

  private fun storageFile(
    namespace: String,
    area: String,
    name: String,
    create: Boolean,
    root: Path = rootDirectory(),
  ): Path? {
    val segments = name.split('/')
    val directory =
      storageDirectory(namespace, area, segments.dropLast(1), create, root) ?: return null
    return checkedFile(directory / segments.last(), create)
  }

  private fun checkedFile(path: Path, create: Boolean): Path? {
    val metadata = fileSystem.metadataOrNull(path)
    if (metadata == null) {
      return if (create) path else null
    }
    check(metadata.symlinkTarget == null && metadata.isRegularFile) {
      "Storage path must be a regular file: $path"
    }
    return path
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

  private inner class DiskLargeFiles(
    private val namespace: String,
    private val segments: List<String>,
  ) : LargeFileStorage {
    override fun directory(name: String): LargeFileStorage =
      DiskLargeFiles(namespace, segments + name.encodeUtf8().hex())

    override suspend fun names(): List<String> =
      withContext(ioDispatcher) {
        val path = directoryPath(create = false) ?: return@withContext emptyList()
        fileSystem.list(path).mapNotNull { entry ->
          val metadata = fileSystem.metadataOrNull(entry)
          // A restore or desktop file browser may leave unrelated files here.
          val encoded = entry.name
          if (
            metadata?.isRegularFile == true &&
              metadata.symlinkTarget == null &&
              encoded.length % 2 == 0 &&
              encoded.all { it in "0123456789abcdef" }
          ) {
            encoded.decodeHex().utf8()
          } else {
            null
          }
        }
      }

    override suspend fun availableBytes(): Long? =
      withContext(ioDispatcher) {
        availableBytes(checkNotNull(directoryPath(create = true)))
      }

    override suspend fun size(name: String): Long? =
      withContext(ioDispatcher) {
        val path = file(name, create = false) ?: return@withContext null
        fileSystem.metadata(path).size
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
        fileSystem.delete(path)
      }
    }

    private fun file(name: String, create: Boolean): Path? {
      val directory = directoryPath(create) ?: return null
      return checkedFile(directory / name.encodeUtf8().hex(), create)
    }

    private fun directoryPath(create: Boolean): Path? {
      val path =
        storageDirectory(
          namespace = namespace,
          area = "large",
          segments = segments,
          create = create,
          root = largeFileDirectory(),
        ) ?: return null
      if (create) {
        excludeFromBackup(path)
      }
      return path
    }
  }
}
