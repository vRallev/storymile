package software.ralf.storymile.downloads

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import software.ralf.storymile.downloads.DownloadGate.Access
import software.ralf.storymile.runtimemode.RuntimeMode
import software.ralf.storymile.user.SubscriptionTier
import software.ralf.storymile.user.UserScope
import software.ralf.storymile.user.UserSession
import software.ralf.storymile.util.mapStateFlow

/** Tracks tier changes and sign-out within the same local profile. */
@Inject
@SingleIn(UserScope::class)
@ContributesBinding(UserScope::class)
class SubscriptionDownloadGate(
  session: UserSession,
  runtimeMode: RuntimeMode = RuntimeMode.Real,
) : DownloadGate {
  // Builds without fake mode omit the controller. A mode switch restarts the app.
  override val access: StateFlow<Access> =
    if (runtimeMode == RuntimeMode.Fake) {
      MutableStateFlow(Access.ENABLED)
    } else {
      session.user.mapStateFlow { user ->
        when (user.subscriptionTier) {
          SubscriptionTier.BASIC -> Access.LOCKED
          SubscriptionTier.PLUS -> Access.ENABLED
        }
      }
    }
}
