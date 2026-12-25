package software.ralf.storymile.downloads

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import software.ralf.storymile.downloads.DownloadGate.Access
import software.ralf.storymile.runtimemode.RuntimeMode
import software.ralf.storymile.runtimemode.RuntimeModeController
import software.ralf.storymile.user.UserScope

/** Enables advance downloads for sample episodes without changing the profile's tier. */
@SingleIn(UserScope::class)
@ContributesBinding(UserScope::class, replaces = [SubscriptionDownloadGate::class])
class RuntimeModeDownloadGate(
  controller: RuntimeModeController,
  real: Lazy<SubscriptionDownloadGate>,
) : DownloadGate {
  override val access: StateFlow<Access> =
    when (controller.mode) {
      RuntimeMode.Real -> real.value.access
      RuntimeMode.Fake -> MutableStateFlow(Access.ENABLED)
    }
}
