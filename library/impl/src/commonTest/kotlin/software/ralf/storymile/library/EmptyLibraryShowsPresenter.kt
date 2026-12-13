package software.ralf.storymile.library

import androidx.compose.runtime.Composable
import software.ralf.app.platform.presenter.BaseModel

/** Supplies the loaded, empty Shows tab in Library tests. */
internal object EmptyLibraryShowsPresenter : LibraryShowsPresenter {
  @Composable override fun present(input: Unit) = model

  val model =
    LibraryShowsPresenter.Model(
      isEmpty = true,
      list = EmptyList,
      selectedShow = null,
      onOpenFirstShow = null,
      onCloseEpisode = null,
      onCloseShow = {},
    )

  private data object EmptyList : BaseModel
}
