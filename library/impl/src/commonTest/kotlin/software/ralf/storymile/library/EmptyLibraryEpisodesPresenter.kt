package software.ralf.storymile.library

import androidx.compose.runtime.Composable
import software.ralf.app.platform.presenter.BaseModel

/** Supplies the loaded, empty state for each episode tab in Library tests. */
internal object EmptyLibraryEpisodesPresenter :
  LibraryQueuePresenter, LibrarySavedPresenter, LibraryHistoryPresenter {
  @Composable override fun present(input: Unit) = model

  val model: LibraryEpisodesPresenter.Model<*> =
    LibraryEpisodesPresenter.Model(
      isEmpty = true,
      list = EmptyList,
      openedEpisode = null,
      onCloseEpisode = {},
    )

  private data object EmptyList : BaseModel
}
