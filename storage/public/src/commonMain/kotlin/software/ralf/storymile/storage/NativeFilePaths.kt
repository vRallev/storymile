package software.ralf.storymile.storage

import okio.Path

/** Native filesystem access for platform libraries that cannot use [FileStorage] directly. */
interface NativeFilePaths {
  /**
   * Avoid this API when Wasm support is required. Use [FileStorage.read] and [FileStorage.write]
   * instead.
   *
   * This directory's absolute path, or null for in-memory and browser storage. Creates the
   * directory on first access and caches the path. The path remains available after scope exit. Use
   * a dedicated child directory for library-owned files. Close the library before clearing that
   * directory or leaving the scope. Direct filesystem access bypasses namespace ownership, scope
   * cancellation, and file-name encoding.
   */
  val path: Path?

  /**
   * Resolves the encoded path for a native API that must move a file synchronously. Returns null
   * when direct access is unavailable. Use only within the owning scope. The caller must serialize
   * the move with all other operations on [name].
   */
  fun filePath(name: String): Path? = null
}
