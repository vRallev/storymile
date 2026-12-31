package software.ralf.storymile.librarysaved

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import software.ralf.app.platform.inject.ContributesRenderer
import software.ralf.app.platform.renderer.ComposeRenderer
import software.ralf.storymile.episodedetails.EpisodeListDetailLayout

@ContributesRenderer
class LibrarySavedRenderer : ComposeRenderer<LibrarySavedPresenterImpl.ListModel>() {
  @Composable
  override fun Compose(model: LibrarySavedPresenterImpl.ListModel, modifier: Modifier) {
    val listState = LocalLibrarySavedListState.current ?: rememberLazyListState()
    EpisodeListDetailLayout(
      loading = model.episodes == null,
      detail = model.selection?.content,
      modifier = modifier,
    ) { listModifier, showSelection ->
      LibrarySavedList(
        episodes = model.episodes.orEmpty(),
        playback = model.playback,
        downloadedEpisodes = model.downloadedEpisodes,
        selectedEpisodeKey = model.selection?.episodeKey.takeIf { showSelection },
        onSelect = model.onSelect,
        onRemove = model.onRemove,
        state = listState,
        modifier = listModifier,
      )
    }
  }
}
