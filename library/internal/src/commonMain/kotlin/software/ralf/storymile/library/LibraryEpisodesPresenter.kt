package software.ralf.storymile.library

import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.compose.ComposePresenter

/** Supplies an episode list, its empty state and its selected destination to the Library pager. */
interface LibraryEpisodesPresenter : ComposePresenter<Unit, LibraryEpisodesPresenter.Model<*>> {
  /** Keep the row data and actions in the child renderer's [list] model. */
  data class Model<out ListT : BaseModel>(
    val isEmpty: Boolean,
    val list: ListT,
    val openedEpisode: BaseModel?,
    val onCloseEpisode: () -> Unit,
    val removal: LibraryRemovalUndo.Removal? = null,
  ) : BaseModel
}

/** Presents the ordered playback queue. */
interface LibraryQueuePresenter : LibraryEpisodesPresenter

/** Presents bookmarked episodes. */
interface LibrarySavedPresenter : LibraryEpisodesPresenter

/** Presents recently played episodes. */
interface LibraryHistoryPresenter : LibraryEpisodesPresenter
