package software.ralf.storymile.libraryhistory

import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.compose.ComposePresenter

/** Presents the current user's listening history in Library. */
interface LibraryHistoryPresenter : ComposePresenter<Unit, LibraryHistoryPresenter.Model> {
  /** Lets Library show the history list, its empty state, or an opened episode. */
  interface Model : BaseModel {
    /** True after the history list loads with no episodes. */
    val isEmpty: Boolean

    /** The history list with its loading state and episode preview. */
    val list: BaseModel

    /** Details of the selected episode, or null at the history list root. */
    val openedEpisode: BaseModel?

    /** Returns to the history list. */
    val onCloseEpisode: () -> Unit
  }
}
