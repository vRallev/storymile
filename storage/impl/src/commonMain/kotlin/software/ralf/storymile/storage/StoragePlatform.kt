package software.ralf.storymile.storage

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CoroutineScope
import software.ralf.storymile.util.ExclusiveResourceOwners

/** Platform storage selected by the application graph. */
abstract class StoragePlatform {
  internal val namespaceOwners = ExclusiveResourceOwners("Storage namespace")

  internal abstract fun createPreferences(
    namespace: String,
    name: String,
    coroutineScope: CoroutineScope,
  ): DataStore<Preferences>

  internal abstract fun databasePath(namespace: String, name: String): String?

  internal abstract suspend fun deleteNamespace(namespace: String)

  /** Returns a directory without accessing disk. [DefaultStorage] encodes each path segment. */
  internal abstract fun files(namespace: String, area: FileStorageArea): FileStorage
}
