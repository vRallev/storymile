package software.ralf.storymile.database

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject

@Inject
@ContributesBinding(AppScope::class)
class WasmExternalDatabaseStorage : ExternalDatabaseStorage {
  override suspend fun hasData(encodedNamespace: String): Boolean =
    PlatformDatabase.manageFiles(encodedNamespace, delete = false)

  override suspend fun deleteData(encodedNamespace: String) {
    PlatformDatabase.manageFiles(encodedNamespace, delete = true)
  }
}
