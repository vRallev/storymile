package software.ralf.storymile.permissions

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import dev.zacsweers.metro.Inject
import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.compose.ComposePresenter

/** Presents the next dialog independently of navigation and the active profile. */
@Inject
class PermissionPresenter(private val dialogs: PermissionDialogs) :
  ComposePresenter<Unit, PermissionPresenter.Model> {
  @Composable
  override fun present(input: Unit): Model {
    val prompt = dialogs.next.collectAsState().value
    return Model(
      request =
        prompt?.let {
          Request(
            id = it.id,
            permission = it.permission,
            claim = { dialogs.claim(it) },
            onLaunched = { dialogs.launched(it) },
          )
        },
      onResume = { dialogs.refresh() },
      onResult = { id -> dialogs.finish(id) },
    )
  }

  /**
   * A renderer must claim the current request before launch and acknowledge a successful launch.
   */
  data class Request(
    val id: String,
    val permission: Permission,
    val claim: () -> Boolean,
    val onLaunched: () -> Unit,
  )

  /** Results can outlive the model that launched the dialog. Report the original request ID. */
  data class Model(
    val request: Request?,
    val onResume: () -> Unit,
    val onResult: (String) -> Unit,
  ) : BaseModel
}
