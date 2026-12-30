package software.ralf.storymile.podcastshows

import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.scene.Scene
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import org.jetbrains.compose.resources.stringResource
import software.ralf.storymile.coil.PodcastArtwork
import software.ralf.storymile.design.PaneDivider
import software.ralf.storymile.design.PodcastRow
import software.ralf.storymile.podcast.shows.impl.generated.resources.Res
import software.ralf.storymile.podcast.shows.impl.generated.resources.podcasts_to_explore

internal data class ShowScene(
  override val entries: List<NavEntry<Int>>,
  override val previousEntries: List<NavEntry<Int>>,
  val catalog: State<ShowContentPresenter.Model>,
  val catalogState: LazyListState,
) : Scene<Int> {
  override val key: Any = entries.last().contentKey

  override val content: @Composable () -> Unit = {
    val catalog = catalog.value
    val scope = LocalNavAnimatedContentScope.current
    val episode = entries.size > 1
    val progress by
      scope.transition.animateFloat(
        transitionSpec = { tween(450) },
        label = "show-pane-progress",
      ) { state ->
        if ((state == EnterExitState.Visible) == episode) 1f else 0f
      }
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 32.dp).clipToBounds()) {
      val gutter = 24.dp
      val paneGap = gutter * 2 + 1.dp
      val paneSpace = maxWidth - paneGap
      val catalogWidth = paneSpace * (0.85f / 2.2f)
      val wideWidth = paneSpace - catalogWidth
      // A direct link has no source list. Center the show until an episode opens beside it.
      val pane = catalog.pane
      val startWidth = if (pane == null) minOf(maxWidth, 800.dp) else wideWidth
      val podcastWidth = { startWidth + (catalogWidth - startWidth) * progress }
      val travel = if (pane == null) (maxWidth - startWidth) / 2 else catalogWidth + paneGap
      val podcastOffset = { travel * (1f - progress) }
      if (!episode && pane != null) {
        ShowList(
          pane = pane,
          selectedId = catalog.podcast.id,
          modifier =
            Modifier.offset { IntOffset(x = (-travel * progress).roundToPx(), y = 0) }
              .width(catalogWidth)
              .fillMaxHeight()
              .testTag("show-list"),
        )
      }
      Box(
        Modifier.offset { IntOffset(x = podcastOffset().roundToPx(), y = 0) }
          .layout { measurable, constraints ->
            val width = constraints.constrainWidth(podcastWidth().roundToPx())
            val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
            layout(width = width, height = placeable.height) {
              placeable.placeRelative(x = 0, y = 0)
            }
          }
          .fillMaxHeight(),
      ) {
        entries.first().Content()
      }
      if (!episode && pane != null) {
        PaneDivider(
          modifier =
            Modifier.offset { IntOffset(x = (podcastOffset() - gutter - 1.dp).roundToPx(), y = 0) }
              .testTag("show-catalog-divider"),
        )
      }
      if (episode) {
        PaneDivider(
          modifier =
            Modifier.offset {
                IntOffset(x = (podcastOffset() + podcastWidth() + gutter).roundToPx(), y = 0)
              }
              .testTag("show-episode-divider"),
        )
        Box(
          Modifier.offset {
              IntOffset(x = (podcastOffset() + podcastWidth() + paneGap).roundToPx(), y = 0)
            }
            .width(wideWidth)
            .fillMaxHeight(),
        ) {
          entries.last().Content()
        }
      }
    }
  }

  @Composable
  private fun ShowList(pane: ShowListPane, selectedId: String, modifier: Modifier) {
    when (pane) {
      is ShowListPane.Saved ->
        FollowedShows(
          shows = pane.shows,
          onShowSelected = pane.onSelect,
          modifier = modifier,
          state = catalogState,
          selectedFeedUrl = selectedId,
        )
      is ShowListPane.Discovery ->
        LazyColumn(
          modifier = modifier,
          state = catalogState,
          contentPadding = PaddingValues(vertical = 16.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          item {
            EpisodesHeading(
              title = stringResource(Res.string.podcasts_to_explore),
              modifier = Modifier.padding(bottom = 8.dp),
            )
          }
          items(pane.podcasts, key = { it.id }) { podcast ->
            PodcastRow(
              title = podcast.title,
              author = podcast.author,
              modifier = Modifier.testTag("discovery-podcast-${podcast.id}"),
              onClick = { pane.onSelect(podcast) },
              selected = selectedId == podcast.id,
              showArrow = true,
            ) { artworkModifier ->
              PodcastArtwork(
                artworkUrl = podcast.artworkUrl,
                modifier = artworkModifier,
                artworkId = podcast.id,
              )
            }
          }
        }
    }
  }
}
