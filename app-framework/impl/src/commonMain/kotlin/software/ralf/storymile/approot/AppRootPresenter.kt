package software.ralf.storymile.approot

import androidx.compose.runtime.Composable
import dev.zacsweers.metro.Inject
import software.ralf.app.platform.presenter.compose.ComposePresenter
import software.ralf.storymile.permissions.PermissionPresenter
import software.ralf.storymile.templates.AppTemplate
import software.ralf.storymile.templates.toAppTemplate
import software.ralf.storymile.user.UserPresenter

/** Keep permission requests outside the navigation and playback state of the active profile. */
@Inject
class AppRootPresenter(
  private val userPresenter: UserPresenter<*>,
  private val permissionPresenter: PermissionPresenter,
) : ComposePresenter<Unit, AppTemplate> {
  @Composable
  override fun present(input: Unit): AppTemplate {
    val template = userPresenter.present(Unit).toAppTemplate()
    val permissions = permissionPresenter.present(Unit)
    return when (template) {
      is AppTemplate.AdaptiveTemplate -> template.copy(permissions = permissions)
    }
  }
}
