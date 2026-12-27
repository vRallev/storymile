package software.ralf.storymile.permissions

import androidx.datastore.core.IOException

/** Represents system grants and the persisted history across application restarts. */
internal class FakePermissionPlatform : PermissionPlatform {
  var grant = PermissionState.NOT_GRANTED
  var storageUnavailable = false
  private val history = mutableSetOf<Permission>()

  override fun check(permission: Permission): PermissionState = grant

  override suspend fun previouslyAsked(): Set<Permission> {
    if (storageUnavailable) {
      throw IOException("Unavailable")
    }
    return history.toSet()
  }

  override suspend fun recordPrompt(permission: Permission) {
    if (storageUnavailable) {
      throw IOException("Full")
    }
    history.add(permission)
  }
}
