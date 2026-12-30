package software.ralf.storymile.storage.testing

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import okio.FileNotFoundException
import okio.Path
import software.ralf.storymile.storage.FileStorage
import software.ralf.storymile.storage.Storage

/** Provides file fault controls and a fixed database path. Preferences and cache access fail. */
class FakeStorage(
  initialFiles: Map<String, ByteArray> = emptyMap(),
  private val databasePath: String? = null,
) : Storage {
  /** Timestamps successful writes and appends. */
  var clock: Clock = Clock.System

  private val content =
    initialFiles.mapValues { File(it.value.copyOf(), clock.now()) }.toMutableMap()

  /** Capacity estimate for both file locations. Set [writeFailure] to simulate a full disk. */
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

  override val files: FileStorage = Files(content)
  override val noBackupFiles: FileStorage = Files(mutableMapOf())

  override val cache: FileStorage
    get() = error("Cache is not configured")

  /** Reads a relative path without applying read failures, barriers, or counters. */
  fun fileContent(path: String): ByteArray? = content[path]?.bytes?.copyOf()

  override fun preferences(name: String): DataStore<Preferences> =
    error("Preferences are not configured")

  override fun databasePath(name: String): String? = databasePath

  private class File(val bytes: ByteArray, val modified: Instant)

  private inner class Files(
    private val entries: MutableMap<String, File>,
    private val prefix: String = "",
  ) : FileStorage {
    override val path: Path? = null

    override fun directory(name: String): FileStorage = Files(entries, "$prefix$name/")

    override suspend fun names(): List<String> =
      entries.keys
        .filter { it.startsWith(prefix) }
        .map { it.removePrefix(prefix) }
        .filterNot { '/' in it }

    override suspend fun availableBytes(): Long? = availableBytes

    override suspend fun size(name: String): Long? = entries[prefix + name]?.bytes?.size?.toLong()

    override suspend fun lastModified(name: String): Instant? = entries[prefix + name]?.modified

    override suspend fun read(name: String): ByteArray? =
      read(name = name, offset = 0, maxBytes = Int.MAX_VALUE)

    override suspend fun read(name: String, offset: Long, maxBytes: Int): ByteArray? {
      require(offset >= 0 && maxBytes > 0)
      readCount++
      readBarrier?.await()
      readFailure?.let { throw it }
      val file = entries[prefix + name]?.bytes ?: return null
      if (offset >= file.size) {
        return byteArrayOf()
      }
      return file.copyOfRange(
        fromIndex = offset.toInt(),
        toIndex = minOf(file.size.toLong(), offset + maxBytes).toInt(),
      )
    }

    override suspend fun write(name: String, content: ByteArray) = modify {
      entries[prefix + name] = File(content.copyOf(), clock.now())
    }

    override suspend fun append(name: String, content: ByteArray) = modify {
      val previous = entries[prefix + name]?.bytes ?: byteArrayOf()
      entries[prefix + name] = File(previous + content, clock.now())
    }

    override suspend fun move(source: String, target: String) = modify {
      entries[prefix + target] =
        entries.remove(prefix + source) ?: throw FileNotFoundException(source)
    }

    private suspend fun modify(block: () -> Unit) {
      writeStarted.complete(Unit)
      try {
        writeBarrier?.await()
        writeFailure?.let { throw it }
        block()
        writeCount++
      } catch (exception: CancellationException) {
        writeCanceled.complete(Unit)
        throw exception
      }
    }

    override suspend fun delete(name: String) {
      entries.remove(prefix + name)
    }

    override suspend fun deleteAll() {
      entries.keys.removeAll { it.startsWith(prefix) }
    }
  }
}
