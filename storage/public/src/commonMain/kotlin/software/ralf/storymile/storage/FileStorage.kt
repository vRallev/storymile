package software.ralf.storymile.storage

import kotlin.time.Instant
import okio.Path

/**
 * Stores files within the owning scope. Names are single file names with no path separators. File
 * operations after scope exit fail with cancellation. Browser storage supports whole-file
 * operations only. On Wasm, [names], [size], bounded reads, [append], and [move] throw
 * [UnsupportedOperationException].
 */
// Native callers need the same name encoding and scope checks as the other file operations.
@Suppress("TooManyFunctions")
interface FileStorage {
  /**
   * Avoid this API when Wasm support is required. Use [read] and [write] instead.
   *
   * This directory's absolute path, or null for in-memory and browser storage. Creates the
   * directory on first access and caches the path. The path remains available after scope exit. Use
   * a dedicated child directory for library-owned files. Close the library before clearing that
   * directory or leaving the scope. Direct filesystem access bypasses namespace ownership, scope
   * cancellation, and file-name encoding.
   */
  val path: Path?

  /**
   * Returns the encoded path for a synchronous native move, or null without native access. Use it
   * within the owning scope and serialize the move with all other operations on [name].
   */
  fun filePath(name: String): Path? = null

  /**
   * Returns storage for a child directory. [name] is one path segment. A write, a capacity check,
   * or access to [path] creates the directory if needed. The handle shares this storage's lifetime.
   */
  fun directory(name: String): FileStorage

  /** Returns the file contents, or null when [name] does not exist. */
  suspend fun read(name: String): ByteArray?

  /** Replaces [name] after all [content] is written. */
  suspend fun write(name: String, content: ByteArray)

  /** Lists file names in this directory, excluding subdirectories. Order is unspecified. */
  suspend fun names(): List<String>

  /**
   * Estimates remaining writable space in bytes, or null if unknown. A write can still fail after
   * this check.
   */
  suspend fun availableBytes(): Long?

  /** Returns the file size in bytes, or null if the file is missing. */
  suspend fun size(name: String): Long?

  /** Returns the last write time, or null if the file or timestamp is unavailable. */
  suspend fun lastModified(name: String): Instant? = null

  /**
   * Reads up to [maxBytes] from the nonnegative byte [offset]. Returns null for a missing file and
   * an empty array at or beyond the end. [maxBytes] must be positive.
   */
  suspend fun read(name: String, offset: Long, maxBytes: Int): ByteArray?

  /**
   * Appends one chunk, creating the file if needed. A failed write can leave a partial chunk. Check
   * [size] before resuming or [delete] the file to restart.
   */
  suspend fun append(name: String, content: ByteArray)

  /**
   * Renames [source] within this directory, replacing [target]. Replacement is atomic when the
   * filesystem supports it. A missing source fails without changing the target.
   */
  suspend fun move(source: String, target: String)

  /** Deletes [name]. A missing file requires no action. */
  suspend fun delete(name: String)

  /**
   * Deletes all files and child directories in this directory. A missing directory requires no
   * action. This handle remains usable. Other directories, storage areas, and preferences are
   * unchanged. Cancellation or an I/O failure can leave the directory partly cleared.
   */
  suspend fun deleteAll()
}
