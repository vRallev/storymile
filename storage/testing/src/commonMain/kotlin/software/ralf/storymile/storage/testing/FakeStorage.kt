package software.ralf.storymile.storage.testing

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import okio.FileNotFoundException
import okio.Path
import software.ralf.storymile.storage.FileStorage
import software.ralf.storymile.storage.LargeFileStorage
import software.ralf.storymile.storage.Storage

/** Provides file fault controls and a fixed database path. Preferences and cache access fail. */
class FakeStorage(
  initialFiles: Map<String, ByteArray> = emptyMap(),
  private val databasePath: String? = null,
) : Storage {
  private val content = initialFiles.mapValues { it.value.copyOf() }.toMutableMap()
  private val largeContent = mutableMapOf<String, ByteArray>()

  /** Capacity estimate returned by [largeFiles]. Set [writeFailure] to simulate a full disk. */
  var availableBytes: Long? = null

  var readBarrier: CompletableDeferred<Unit>? = null
  var writeBarrier: CompletableDeferred<Unit>? = null
  var readFailure: Exception? = null
  var writeFailure: Exception? = null
  var readCount = 0
    private set

  var writeCount = 0
    private set

  val writeStarted = CompletableDeferred<Unit>()
  val writeCanceled = CompletableDeferred<Unit>()

  override val files: FileStorage = Files("")
  override val largeFiles: LargeFileStorage = LargeFiles("")

  override val cache: FileStorage
    get() = error("Cache is not configured")

  /** Reads a relative path without applying read failures, barriers, or counters. */
  fun fileContent(path: String): ByteArray? = content[path]?.copyOf()

  override fun preferences(name: String): DataStore<Preferences> =
    error("Preferences are not configured")

  override fun databasePath(name: String): String? = databasePath

  private inner class LargeFiles(private val prefix: String) : LargeFileStorage {
    override fun directory(name: String): LargeFileStorage = LargeFiles("$prefix$name/")

    override suspend fun names(): List<String> =
      largeContent.keys
        .filter { it.startsWith(prefix) }
        .map { it.removePrefix(prefix) }
        .filterNot { '/' in it }

    override suspend fun availableBytes(): Long? = availableBytes

    override suspend fun size(name: String): Long? = largeContent[prefix + name]?.size?.toLong()

    override suspend fun read(name: String, offset: Long, maxBytes: Int): ByteArray? {
      require(offset >= 0 && maxBytes > 0)
      readFailure?.let { throw it }
      val file = largeContent[prefix + name] ?: return null
      if (offset >= file.size) {
        return byteArrayOf()
      }
      return file.copyOfRange(
        fromIndex = offset.toInt(),
        toIndex = minOf(file.size.toLong(), offset + maxBytes).toInt(),
      )
    }

    override suspend fun append(name: String, content: ByteArray) {
      writeFailure?.let { throw it }
      largeContent[prefix + name] = (largeContent[prefix + name] ?: byteArrayOf()) + content
    }

    override suspend fun move(source: String, target: String) {
      writeFailure?.let { throw it }
      largeContent[prefix + target] =
        largeContent.remove(prefix + source) ?: throw FileNotFoundException(source)
    }

    override suspend fun delete(name: String) {
      largeContent.remove(prefix + name)
    }
  }

  private inner class Files(private val relativePath: String) : FileStorage {
    override val path: Path? = null

    override fun directory(name: String): FileStorage = Files("$relativePath$name/")

    override suspend fun read(name: String): ByteArray? {
      readCount++
      readBarrier?.await()
      readFailure?.let { throw it }
      return content["$relativePath$name"]?.copyOf()
    }

    override suspend fun write(name: String, content: ByteArray) {
      writeStarted.complete(Unit)
      try {
        writeBarrier?.await()
        writeFailure?.let { throw it }
        this@FakeStorage.content["$relativePath$name"] = content.copyOf()
        writeCount++
      } catch (exception: CancellationException) {
        writeCanceled.complete(Unit)
        throw exception
      }
    }

    override suspend fun delete(name: String) {
      content.remove("$relativePath$name")
    }

    override suspend fun deleteAll() {
      content.keys.removeAll { it.startsWith(relativePath) }
    }
  }
}
