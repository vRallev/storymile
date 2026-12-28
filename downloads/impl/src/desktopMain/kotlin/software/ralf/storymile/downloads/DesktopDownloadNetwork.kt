package software.ralf.storymile.downloads

import dev.zacsweers.metro.ContributesBinding
import kotlinx.coroutines.flow.Flow
import software.ralf.storymile.user.UserScope

/** Desktop cannot reliably identify the transport of the active route. */
@ContributesBinding(UserScope::class)
class DesktopDownloadNetwork : DownloadNetwork {
  override val route: Flow<DownloadPreferences.Network>? = null
}
