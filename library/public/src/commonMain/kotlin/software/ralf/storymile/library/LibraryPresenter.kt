package software.ralf.storymile.library

import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.compose.ComposePresenter
import software.ralf.storymile.deeplinks.DeepLink

/** Presents the user's library and its discovery navigation stack for the app's content slot. */
interface LibraryPresenter<ModelT : LibraryPresenter.Model> :
  ComposePresenter<LibraryPresenter.Input, ModelT> {
  /** Without a request, Library retains the selected page. */
  data class Input(
    /** Opens this page and closes discovery and details. Clear after the first composition. */
    val deepLink: DeepLink.Library? = null,
  )

  /** Library content with its tab-selection action. */
  interface Model : BaseModel {
    /** Returns to the selected Library page and closes open details. Safe to call at the root. */
    val onLibrarySelected: () -> Unit
  }
}
