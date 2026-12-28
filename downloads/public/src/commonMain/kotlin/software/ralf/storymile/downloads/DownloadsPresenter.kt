package software.ralf.storymile.downloads

import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.compose.ComposePresenter

/** Presents episodes available for offline listening. */
interface DownloadsPresenter<ModelT : DownloadsPresenter.Model> : ComposePresenter<Unit, ModelT> {
  /** Download content and its tab-selection action. */
  interface Model : BaseModel {
    /** Returns to the list from episode details or discovery. */
    val onDownloadsSelected: () -> Unit
  }
}
