package software.ralf.storymile.downloads

import dev.zacsweers.metro.ContributesBinding
import kotlinx.coroutines.flow.Flow
import software.ralf.storymile.user.UserScope

/** Browsers do not offer advance downloads. */
@ContributesBinding(UserScope::class)
class BrowserDownloadNetwork : DownloadNetwork {
  override val route: Flow<DownloadPreferences.Network>? = null
}
