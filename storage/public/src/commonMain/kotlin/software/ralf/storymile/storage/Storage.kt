package software.ralf.storymile.storage

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CoroutineScope

/**
 * Scope-owned preferences, durable files, and caches. Inject with `@ForScope(AppScope::class)` for
 * app data. Each namespace has separate preferences, files, and caches. Scope exit stops access and
 * preserves saved data.
 *
 * Persistent storage uses DataStore files on Android, Desktop, and iOS:
 * - Android: preferences and files use private `filesDir`; caches use `cacheDir`.
 * - Desktop: preferences and files use `~/.storymile/storage`; caches use the OS cache directory.
 * - iOS: preferences and files use Application Support; caches use Caches in the app sandbox.
 *
 * Wasm stores preferences in browser local storage. Files and caches use separate directories in
 * the browser's origin-private filesystem. Browser storage is isolated by origin and subject to
 * browser quotas and eviction.
 */
interface Storage {
  /** Durable files in this scope's directory. */
  val files: FileStorage

  /**
   * Durable files that can be downloaded again. Mobile platforms exclude this area from backups.
   * Returns null when the platform does not support large files, including browser storage.
   */
  val largeFiles: LargeFileStorage?
    get() = null

  /**
   * Temporary files isolated from [files]. The system can remove cached data; recreate it as
   * needed.
   */
  val cache: FileStorage

  /**
   * Returns a named preferences store. Names contain only letters, digits, underscores, and
   * hyphens. Preference keys belong to the caller. Repeated calls return the same store. Reads and
   * updates wait for the previous namespace owner's cleanup.
   */
  fun preferences(name: String): DataStore<Preferences>

  /**
   * Returns a stable database path in this scope, or null for in-memory storage. Names contain only
   * letters, digits, underscores, and hyphens. Native platforms create the parent directory; the
   * browser returns a virtual filename for its SQLite filesystem. This call can perform blocking
   * filesystem work. The caller owns the database and must close it before scope exit.
   */
  fun databasePath(name: String): String?

  /** Creates storage for an owning coroutine scope. */
  interface Factory {
    /**
     * Creates storage and claims its namespace.
     *
     * [namespace] contains only letters, digits, underscores, and hyphens. Use `common` for app
     * data and `user-<five-digit ID>` for user data. An active namespace cannot be shared. File
     * operations and preference reads and updates wait for the previous owner's cleanup to finish.
     *
     * [coroutineScope] must be a dedicated child of the owning scope. The caller cancels it to stop
     * storage access while preserving saved data.
     *
     * Set [mustBePersistent] for data that must survive an app restart when the host supports
     * persistent storage.
     */
    fun create(
      namespace: String,
      coroutineScope: CoroutineScope,
      mustBePersistent: Boolean = false,
    ): Storage

    /**
     * Permanently deletes the files, preferences, databases, and caches for [namespace]. Pass a
     * `user-<five-digit ID>` namespace after canceling its owner and closing its databases. A
     * missing namespace is already deleted.
     */
    suspend fun delete(namespace: String)
  }
}
