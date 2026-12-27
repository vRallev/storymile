package software.ralf.storymile.permissions

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding

/** Desktop, iOS and Wasm currently have no runtime permission prompts. */
@ContributesBinding(AppScope::class)
class GrantedPermissionPlatform : PermissionPlatform {
  override fun check(permission: Permission): PermissionState = PermissionState.GRANTED

  override suspend fun previouslyAsked(): Set<Permission> = emptySet()

  override suspend fun recordPrompt(permission: Permission) = Unit
}
