package software.ralf.storymile.downloads

import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import software.ralf.app.platform.inject.metro.ContributesScoped
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.Scoped
import software.ralf.app.platform.scope.coroutine.launch
import software.ralf.storymile.permissions.Permission
import software.ralf.storymile.permissions.PermissionRepository
import software.ralf.storymile.permissions.RequestPolicy
import software.ralf.storymile.user.UserScope

/** A queued episode alone does not justify opening a system dialog. */
@SingleIn(UserScope::class)
@ContributesScoped(UserScope::class)
class DownloadPermissionObserver(
  private val downloads: DownloadWorkState,
  private val permissions: PermissionRepository,
) : Scoped {
  override fun onEnterScope(scope: Scope) {
    scope.launch {
      downloads.state
        .map { it?.progress != null }
        .distinctUntilChanged()
        .collectLatest { active ->
          if (active) {
            val request = permissions.request(Permission.NOTIFICATIONS, RequestPolicy.ASK_ONCE)
            try {
              awaitCancellation()
            } finally {
              // The transfer or profile may end before an activity resumes.
              request.cancel()
            }
          }
        }
    }
  }
}
