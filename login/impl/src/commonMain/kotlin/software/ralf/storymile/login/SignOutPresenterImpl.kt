package software.ralf.storymile.login

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import software.ralf.storymile.login.SignOutPresenter.Dialog
import software.ralf.storymile.login.SignOutPresenter.Model
import software.ralf.storymile.login.SignOutPresenter.Status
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
  override fun present(input: String): Model {
    val wipeState by userManager.profileWipeState.collectAsState()
    var showConfirmation by remember(input) { mutableStateOf(false) }
    var deleteRequested by remember(input) { mutableStateOf(false) }

    fun status(): Status =
      when {
        wipeState == ProfileWipeState.WIPING -> Status.WIPING
        !deleteRequested -> Status.CONFIRM
        wipeState == ProfileWipeState.FAILED -> Status.FAILED
        // A successful wipe replaces the user scope and closes this dialog.
        else -> Status.WIPING
      }

    return Model(
      onRequest = {
        if (!showConfirmation) {
          deleteRequested = false
          showConfirmation = true
        }
      },
      dialog =
        if (showConfirmation) {
          Dialog(
            status = status(),
            onKeepData = {
              if (showConfirmation && status() != Status.WIPING) {
                showConfirmation = false
                userSession.setSignedIn(signedIn = false)
              }
            },
            onDeleteData = {
              if (showConfirmation && status() != Status.WIPING) {
                deleteRequested = true
                userManager.signOutAndWipeStorage(storageId = input)
              }
            },
            onDismiss = {
              if (showConfirmation && status() != Status.WIPING) {
                showConfirmation = false
              }
            },
          )
        } else {
          null
        },
    )
  }
}
