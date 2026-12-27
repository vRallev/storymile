package software.ralf.storymile

import androidx.compose.runtime.Composable
import dev.zacsweers.metro.Inject
import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.compose.ComposePresenter
import software.ralf.storymile.approot.AppRootPresenter
import software.ralf.storymile.permissions.PermissionPresenter
import software.ralf.storymile.templates.AppTemplate
import software.ralf.storymile.templates.AppTemplatePresenter

/** Keep the permission host alive while navigation or a profile change replaces the content. */
@Inject
class AndroidRootPresenter(
  root: AppRootPresenter,
  templateFactory: AppTemplatePresenter.Factory,
  private val permissions: PermissionPresenter,
) : ComposePresenter<Unit, AndroidRootPresenter.Model> {
  private val template = templateFactory.createAppTemplatePresenter(root)

  @Composable
  override fun present(input: Unit): Model {
    return Model(template = template.present(Unit), permissions = permissions.present(Unit))
  }

  /** Android system dialogs are independent of the shared template's visual overlay. */
  data class Model(val template: AppTemplate, val permissions: BaseModel) : BaseModel
}
