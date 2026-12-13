package software.ralf.storymile.login

import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.compose.ComposePresenter

/** Confirms sign-out for the current profile. */
interface SignOutPresenter : ComposePresenter<Unit, SignOutPresenter.Model> {
  /** The sign-out action and its optional confirmation. */
  interface Model : BaseModel {
    /** Opens the confirmation if it is closed. */
    val onRequest: () -> Unit

    /** The dialog to render while the user confirms or waits for sign-out. */
    val dialog: BaseModel?
  }
}
