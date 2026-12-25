package software.ralf.storymile.storage

/**
 * Durable, replaceable data in the owning scope, separate from whole files and caches. Pass one
 * path segment per name. Operations are serialized within a scope and fail after its cancellation.
 */
interface LargeFileStorage {
  /** Returns an isolated child directory. */
  fun directory(name: String): LargeFileStorage

  /** Lists file names in this directory, excluding subdirectories. Order is unspecified. */
  suspend fun names(): List<String>

  /**
   * Estimates remaining writable space in bytes, or null if unknown. A write can still fail after
   * this check.
   */
  suspend fun availableBytes(): Long?

  /** Returns the file size in bytes, or null if the file is missing. */
  suspend fun size(name: String): Long?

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

  /** Deletes [name] if present. */
  suspend fun delete(name: String)
}
