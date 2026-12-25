package software.ralf.storymile.downloads

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import software.ralf.storymile.downloads.DownloadGate.Access
import software.ralf.storymile.user.UserScope

/** Browser playback supports the current episode cache only. */
@SingleIn(UserScope::class)
@ContributesBinding(UserScope::class)
class UnavailableDownloadGate : DownloadGate {
  override val access: StateFlow<Access> = MutableStateFlow(Access.UNAVAILABLE)
}
