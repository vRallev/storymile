package software.ralf.storymile.library.episodes

import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import software.ralf.app.platform.inject.ContributesRenderer
import software.ralf.app.platform.renderer.ComposeRenderer
import software.ralf.storymile.design.ListDivider
import software.ralf.storymile.design.ReorderableEpisodeList
import software.ralf.storymile.episodedetails.EpisodeListDetailLayout
import software.ralf.storymile.library.episodes.LibraryEpisodeListPresenter.ListModel
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.podcast.EpisodeSnapshot

/** Renders Queue and Saved with independent scroll positions and the same detail pane. */
@ContributesRenderer
class LibraryEpisodeListRenderer : ComposeRenderer<ListModel>() {
  @Composable
  override fun Compose(model: ListModel, modifier: Modifier) {
    val reorder = model.onReorder
    val list = if (reorder == null) EpisodeList.Saved else EpisodeList.Queue
    val listState = list.listState()
    EpisodeListDetailLayout(
      loading = model.episodes == null,
      detail = model.selection?.content,
      modifier = modifier,
    ) { listModifier, showSelection ->
      val episodes = model.episodes.orEmpty()
      val selected = model.selection?.episodeKey.takeIf { showSelection }
      BoxWithConstraints(listModifier) {
        val compact = maxWidth / LocalDensity.current.fontScale < 400.dp
        val padding = PaddingValues(vertical = 16.dp)
        val content = Modifier.fillMaxSize().testTag("${list.tag}-list")
        if (reorder != null) {
          ReorderableEpisodeList(
            episodes = episodes,
            key = { it.episodeKey.encode() },
            title = { it.episode.title },
            onReorder = reorder,
            modifier = content,
            state = listState,
            contentPadding = padding,
          ) { index, details, handle ->
            EpisodeRow(model, list, details, index, compact, selected, handle)
          }
        } else {
          LazyColumn(modifier = content, state = listState, contentPadding = padding) {
            itemsIndexed(episodes, key = { _, episode -> episode.episodeKey.encode() }) {
              index,
              details ->
              Column(
                Modifier.animateItem(fadeInSpec = null, fadeOutSpec = tween(durationMillis = 150)),
              ) {
                EpisodeRow(model, list, details, index, compact, selected)
              }
            }
          }
        }
      }
    }
  }

  @Composable
  private fun EpisodeRow(
    model: ListModel,
    list: EpisodeList,
    details: EpisodeSnapshot,
    index: Int,
    compact: Boolean,
    selected: EpisodeKey?,
    reorderHandle: (@Composable (Modifier, Color) -> Unit)? = null,
  ) {
    if (index > 0) {
      ListDivider(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
    }
    LibraryEpisodeItem(
      list = list,
      details = details,
      index = index,
      compact = compact,
      selected = selected?.let { it == details.episodeKey },
      onSelect = { model.onSelect(details) },
      onRemove = { model.onRemove(details) },
      reorderHandle = reorderHandle,
    )
  }
}
