package software.ralf.storymile.permissions

import kotlinx.coroutines.flow.StateFlow

/** Coordinates permission requests from all features and profiles in the application. */
interface PermissionRepository {
  /** Observe the system grant. It refreshes on resume and after a permission result. */
  fun state(permission: Permission): StateFlow<PermissionState>

  /**
   * Ask when the app is visible. Requests for the same permission share one dialog. Cancel the
   * returned request when the feature no longer needs the permission.
   */
  fun request(permission: Permission, policy: RequestPolicy): PermissionRequest
}
