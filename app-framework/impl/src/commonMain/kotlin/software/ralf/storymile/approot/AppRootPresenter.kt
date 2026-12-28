package software.ralf.storymile.approot

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Inject
import software.ralf.app.platform.presenter.compose.ComposePresenter
import software.ralf.storymile.deeplinks.DeepLinkHandler
import software.ralf.storymile.permissions.PermissionPresenter
import software.ralf.storymile.templates.AppTemplate
import software.ralf.storymile.templates.toAppTemplate
import software.ralf.storymile.user.UserPresenter

/** Keep permission requests outside the navigation and playback state of the active profile. */
@Inject
class AppRootPresenter(
  private val userPresenter: UserPresenter<*>,
  private val permissionPresenter: PermissionPresenter,
  private val deepLinks: DeepLinkHandler,
) : ComposePresenter<Unit, AppTemplate> {
  @Composable
  override fun present(input: Unit): AppTemplate {
    val request by deepLinks.pending.collectAsState()
    var navigationId by remember { mutableLongStateOf(0) }
    val template = userPresenter.present(UserPresenter.Input(request?.destination)).toAppTemplate()
    val permissions = permissionPresenter.present(Unit)
    // Child presenters apply the destination before the request is acknowledged. Keep the
    // navigation ID in the template so a slow renderer cannot miss the playback collapse.
    request?.let { link ->
      SideEffect {
        if (deepLinks.consume(link)) {
          navigationId++
        }
      }
    }
    return when (template) {
      is AppTemplate.AdaptiveTemplate ->
        template.copy(permissions = permissions, navigationId = navigationId)
    }
  }
}
