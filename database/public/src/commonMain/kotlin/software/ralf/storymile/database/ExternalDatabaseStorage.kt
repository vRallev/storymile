package software.ralf.storymile.database

/**
 * Finds and deletes databases stored outside the regular files for a storage namespace.
 *
 * Use this contract when deciding whether an existing namespace has data or when wiping a retired
 * namespace. A namespace can contain a database even if it has no preferences, files, or cache. On
 * Wasm, SQLite owns these files in its browser storage pool. Databases stored within the regular
 * namespace directory are covered by the storage backend's own namespace operations.
 *
 * Pass the namespace encoded as lowercase UTF-8 hex, the same encoding used for database paths. For
 * example, pass `757365722d6775657374` for `user-guest`. Pass the encoded namespace alone.
 *
 * Use this contract for persistent storage. An in-memory profile has no external database files.
 * Implementations report I/O failures to the caller so a failed wipe can be retried.
 */
interface ExternalDatabaseStorage {
  /** Returns whether the external database backend has files for [encodedNamespace]. */
  suspend fun hasData(encodedNamespace: String): Boolean

  /**
   * Deletes the external database files for [encodedNamespace]. Close and await teardown of that
   * namespace's databases before calling. A different namespace can stay open. Repeating the call
   * after a complete or partial deletion is safe.
   */
  suspend fun deleteData(encodedNamespace: String)
}
