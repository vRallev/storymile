package software.ralf.storymile.login

import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.compose.ComposePresenter

/** Confirms sign-out for the local profile identified by the input storage ID. */
interface SignOutPresenter : ComposePresenter<String, SignOutPresenter.Model> {
  /** Either the sign-out action or the open confirmation. */
  sealed class Model : BaseModel

  /** Sign-out is available from Settings. */
  data class Idle(
    /** Prompts the user to choose what to do with their local data. */
    val onRequest: () -> Unit,
  ) : Model()

  /** State and actions shown in the sign-out dialog. */
  data class Dialog(
    /** Status of the sign-out request. */
    val status: Status,
    /** Signs out and keeps the local profile. */
    val onKeepData: () -> Unit,
    /** Signs out and permanently deletes the local profile. */
    val onDeleteData: () -> Unit,
    /** Closes the dialog before sign-out starts or after it fails. */
    val onDismiss: () -> Unit,
  ) : Model()

  /** The current step of the confirmation. */
  enum class Status {
    /** The user can choose an action. */
    CONFIRM,
    /** Sign-out and deletion are in progress. */
    WIPING,
    /** Sign-out with deletion could not complete. */
    FAILED,
  }
}
