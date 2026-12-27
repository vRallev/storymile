package software.ralf.storymile.permissions

/** Reads the current system grant and stores launch history separately from that grant. */
interface PermissionPlatform {
  fun check(permission: Permission): PermissionState

  suspend fun previouslyAsked(): Set<Permission>

  suspend fun recordPrompt(permission: Permission)
}
