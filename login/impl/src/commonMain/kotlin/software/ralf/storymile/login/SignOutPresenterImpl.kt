package software.ralf.storymile.login

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import software.ralf.app.platform.presenter.BaseModel
import software.ralf.storymile.user.UserManager
import software.ralf.storymile.user.UserManager.ProfileWipeState
import software.ralf.storymile.user.UserScope
import software.ralf.storymile.user.UserSession

@Inject
@ContributesBinding(UserScope::class)
class SignOutPresenterImpl(
  private val userManager: UserManager,
  private val userSession: UserSession,
) : SignOutPresenter {
  @Composable
  override fun present(input: Unit): Model {
    var showConfirmation by remember { mutableStateOf(false) }
    if (!showConfirmation) {
      return Model(onRequest = { showConfirmation = true }, dialog = null)
    }

    // A new confirmation must not inherit a failed attempt from a dismissed dialog.
    var deleteRequested by remember { mutableStateOf(false) }
    val wipeState by userManager.profileWipeState.collectAsState()

    fun status(): Status =
      when {
        wipeState == ProfileWipeState.WIPING -> Status.WIPING
        !deleteRequested -> Status.CONFIRM
        wipeState == ProfileWipeState.FAILED -> Status.FAILED
        // A successful wipe replaces the user scope and closes this dialog.
        else -> Status.WIPING
      }

    fun canAct(): Boolean = showConfirmation && status() != Status.WIPING

    val dialog =
      Dialog(
        status = status(),
        onKeepData = {
          if (canAct()) {
            showConfirmation = false
            userSession.setSignedIn(signedIn = false)
          }
        },
        onDeleteData = {
          if (canAct()) {
            deleteRequested = true
            userManager.signOutAndWipeStorage(storageId = userSession.storageId)
          }
        },
        onDismiss = {
          if (canAct()) {
            showConfirmation = false
          }
        },
      )
    return Model(onRequest = {}, dialog = dialog)
  }

  /** The renderer handles the dialog actions and status within this module. */
  data class Model(
    override val onRequest: () -> Unit,
    override val dialog: Dialog?,
  ) : SignOutPresenter.Model

  /** A failed deletion allows another attempt or dismissal. */
  enum class Status {
    CONFIRM,
    WIPING,
    FAILED,
  }

  /** Sign-out choices are disabled while a profile wipe is in progress. */
  data class Dialog(
    val status: Status,
    val onKeepData: () -> Unit,
    val onDeleteData: () -> Unit,
    val onDismiss: () -> Unit,
  ) : BaseModel
}
