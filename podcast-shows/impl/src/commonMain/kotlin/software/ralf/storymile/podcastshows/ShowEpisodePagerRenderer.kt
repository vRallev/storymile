package software.ralf.storymile.podcastshows

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import software.ralf.app.platform.inject.ContributesRenderer
import software.ralf.app.platform.renderer.ComposeRenderer
import software.ralf.app.platform.renderer.Render
import software.ralf.storymile.episodedetails.EpisodeDetailsTitleBar
import software.ralf.storymile.episodedetails.LocalEpisodeDetailsPane
import software.ralf.storymile.screen.LocalScreenSize
import software.ralf.storymile.screen.ScreenSize

/** Lets phones page through full-screen details. A visible show pane already supports selection. */
@ContributesRenderer
class ShowEpisodePagerRenderer : ComposeRenderer<ShowEpisodePagerPresenter.Model>() {
  @Composable
  override fun Compose(model: ShowEpisodePagerPresenter.Model, modifier: Modifier) {
    // Keep the notes' scroll position when the same page moves into or out of a pane.
    val pageState = rememberSaveableStateHolder()
    @Composable
    fun Details(page: Int, pageModifier: Modifier) {
      model.pages[page]?.let { details ->
        pageState.SaveableStateProvider(model.episodes[page].id) { Render(details, pageModifier) }
      }
    }

    if (
      LocalShowPane.current ||
        LocalScreenSize.current.category != ScreenSize.Category.PHONE ||
        model.episodes.size == 1
    ) {
      Details(model.selectedPage, modifier)
      return
    }

    // Restore the presenter's selection, without restoring a half-finished drag.
    val state = remember { PagerState(currentPage = model.selectedPage) { model.episodes.size } }
    val currentModel by rememberUpdatedState(model)
    DisposableEffect(state) {
      currentModel.onPagingChange(true)
      onDispose { currentModel.onPagingChange(false) }
    }
    LaunchedEffect(state) {
      // A second swipe can start before the first fling settles.
      snapshotFlow { state.currentPage }.collect { currentModel.onSelectPage(it) }
    }
    val flingBehavior = PagerDefaults.flingBehavior(state)
    Column(modifier.fillMaxSize().podcastScreenTransition()) {
      // Drags can start on the fixed bar as well as on the moving content.
      EpisodeDetailsTitleBar(
        onBack = model.onBack,
        onOpenSettings = model.onOpenSettings,
        modifier =
          Modifier.scrollable(
            state = state,
            orientation = Orientation.Horizontal,
            reverseDirection = LocalLayoutDirection.current == LayoutDirection.Ltr,
            flingBehavior = flingBehavior,
          ),
      )
      CompositionLocalProvider(LocalEpisodeDetailsPane provides true) {
        HorizontalPager(
          state = state,
          modifier = Modifier.weight(1f),
          flingBehavior = flingBehavior,
          key = { model.episodes[it].id },
        ) { page ->
          Details(page, Modifier)
        }
      }
    }
  }
}
