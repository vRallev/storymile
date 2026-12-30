package software.ralf.storymile.podcastshows

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import software.ralf.app.platform.inject.ContributesRenderer
import software.ralf.app.platform.renderer.ComposeRenderer
import software.ralf.storymile.design.TitleBar
import software.ralf.storymile.templates.LocalAnimatedVisibilityScope
import software.ralf.storymile.templates.LocalSharedTransitionScope
import software.ralf.storymile.theme.AppTheme

internal val LocalShowParentVisibilityScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

internal val LocalShowPane = compositionLocalOf { false }

@ContributesRenderer
class ShowRenderer : ComposeRenderer<ShowPresenterImpl.Model>() {
  @Composable
  override fun Compose(model: ShowPresenterImpl.Model, modifier: Modifier) {
    // Direct opens have no catalog artwork to wait for. Use the parent navigation transition.
    val screen =
      if (model.content.pane == null) {
        modifier.background(AppTheme.colorScheme.background)
      } else {
        modifier.podcastScreenTransition()
      }
    BoxWithConstraints(screen.fillMaxSize().clipToBounds()) {
      val wide = maxWidth.supportsShowPanes(LocalDensity.current.fontScale)
      val initialListIndex =
        when (val pane = model.content.pane) {
          is ShowListPane.Discovery -> {
            val selectedIndex = pane.podcasts.indexOfFirst { it.id == model.content.podcast.id }
            if (selectedIndex > 0) selectedIndex + 1 else 0
          }
          is ShowListPane.Saved ->
            pane.shows.indexOfFirst { it.feedUrl == model.content.podcast.id }.coerceAtLeast(0)
          null -> 0
        }
      val catalogState = rememberLazyListState(initialFirstVisibleItemIndex = initialListIndex)
      val renderer = remember { ShowBackstackRenderer() }
      Column(
        Modifier.fillMaxSize()
          .then(
            if (wide) Modifier.testTag("show-screen") else Modifier,
          ),
      ) {
        if (wide && model.content.source != ShowSource.Library) {
          TitleBar(
            title = model.content.source.title(),
            onBack = model.onBack,
            onOpenSettings = model.content.onOpenSettings,
            backButtonModifier = Modifier.testTag("show-back"),
          )
        }
        CompositionLocalProvider(
          LocalShowPane provides wide,
          LocalShowParentVisibilityScope provides LocalAnimatedVisibilityScope.current,
          LocalSharedTransitionScope provides
            if (wide && model.backstack.size > 1) null else LocalSharedTransitionScope.current,
        ) {
          renderer.RenderBackstack(model, catalogState, Modifier.weight(1f))
        }
      }
    }
  }
}
