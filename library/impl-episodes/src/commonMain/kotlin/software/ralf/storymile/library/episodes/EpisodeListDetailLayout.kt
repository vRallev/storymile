package software.ralf.storymile.library.episodes

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.renderer.Render
import software.ralf.storymile.design.PaneDivider
import software.ralf.storymile.design.supportsListDetailPanes
import software.ralf.storymile.episodedetails.LocalEpisodeDetailsPane
import software.ralf.storymile.templates.LocalSharedTransitionScope

/** Shows the loaded Library list alone or beside its detail pane. */
@Composable
internal fun <T> EpisodeListDetailLayout(
  episodes: List<T>?,
  detail: BaseModel?,
  modifier: Modifier,
  list: @Composable (episodes: List<T>, showSelection: Boolean, compact: Boolean) -> Unit,
) {
  BoxWithConstraints(modifier.fillMaxSize()) {
    if (episodes == null) {
      CircularProgressIndicator(Modifier.align(Alignment.Center))
      return@BoxWithConstraints
    }
    val sidePadding = if (maxWidth < 600.dp) 20.dp else 32.dp
    val fontScale = LocalDensity.current.fontScale
    val wide = maxWidth.supportsListDetailPanes(fontScale)
    // Side-by-side panes must not match shared elements across navigation entries.
    CompositionLocalProvider(
      LocalSharedTransitionScope provides LocalSharedTransitionScope.current.takeUnless { wide },
    ) {
      Row(Modifier.fillMaxSize()) {
        BoxWithConstraints(
          Modifier.weight(1.25f).fillMaxHeight().padding(horizontal = sidePadding),
        ) {
          // Size rows for the space left after the detail pane and padding.
          val compact = maxWidth / fontScale < 400.dp
          list(episodes, wide, compact)
        }
        if (wide) {
          PaneDivider()
          Box(Modifier.weight(1f).fillMaxHeight()) {
            if (detail != null) {
              CompositionLocalProvider(LocalEpisodeDetailsPane provides true) { Render(detail) }
            }
          }
        }
      }
    }
  }
}
