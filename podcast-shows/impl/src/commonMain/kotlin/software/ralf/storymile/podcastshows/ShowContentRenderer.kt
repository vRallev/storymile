package software.ralf.storymile.podcastshows

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import software.ralf.app.platform.inject.ContributesRenderer
import software.ralf.app.platform.renderer.ComposeRenderer
import software.ralf.storymile.coil.PodcastArtwork
import software.ralf.storymile.design.ListDivider
import software.ralf.storymile.design.TitleBar
import software.ralf.storymile.podcast.shows.impl.generated.resources.Res
import software.ralf.storymile.podcast.shows.impl.generated.resources.episodes
import software.ralf.storymile.podcast.shows.impl.generated.resources.follow
import software.ralf.storymile.podcast.shows.impl.generated.resources.following
import software.ralf.storymile.podcast.shows.impl.generated.resources.hide_description
import software.ralf.storymile.podcast.shows.impl.generated.resources.no_description
import software.ralf.storymile.podcast.shows.impl.generated.resources.show_description
import software.ralf.storymile.podcastshows.PodcastSharedElement.Companion.podcastSharedElement
import software.ralf.storymile.templates.LocalAnimatedVisibilityScope
import software.ralf.storymile.theme.AppTheme

@ContributesRenderer
class ShowContentRenderer : ComposeRenderer<ShowContentPresenter.Model>() {
  @Composable
  override fun Compose(model: ShowContentPresenter.Model, modifier: Modifier) {
    val detailState = key(model.podcast.id) { rememberLazyListState() }
    WithSinglePaneWidth(
      modifier
        .fillMaxSize()
        .then(if (LocalShowPane.current) Modifier else Modifier.podcastScreenTransition())
        .testTag(if (LocalShowPane.current) "show-content" else "show-screen"),
    ) { singlePaneWidth ->
      val edgeToEdgeEpisodes = singlePaneWidth != null && singlePaneWidth < 600.dp
      val contentModifier = Modifier.padding(horizontal = if (edgeToEdgeEpisodes) 16.dp else 0.dp)
      Column(Modifier.fillMaxSize()) {
        if (!LocalShowPane.current) {
          TitleBar(
            title = model.source.title(),
            onBack = model.onBack,
            onOpenSettings = model.onOpenSettings,
            backButtonModifier = Modifier.testTag("show-back"),
          )
        }
        Row(
          Modifier.weight(1f)
            .padding(horizontal = if (LocalShowPane.current || edgeToEdgeEpisodes) 0.dp else 32.dp),
        ) {
          LazyColumn(
            modifier = Modifier.weight(1.35f).testTag("show-detail"),
            state = detailState,
            contentPadding = PaddingValues(vertical = 16.dp),
          ) {
            item {
              Column(contentModifier.padding(bottom = 24.dp)) {
                PodcastDetails(model = model, modifier = Modifier.fillMaxWidth())
                AnimatedVisibility(visible = model.descriptionExpanded) {
                  Description(model)
                }
              }
            }
            item {
              ListDivider(modifier = contentModifier.padding(bottom = 24.dp))
            }
            item {
              Column(
                contentModifier.padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
              ) {
                EpisodesHeading(stringResource(Res.string.episodes))
                EpisodesStatus(model.episodes)
              }
            }
            itemsIndexed(model.episodes.episodes, key = { _, episode -> episode.key }) {
              index,
              episode ->
              Column {
                if (index > 0) {
                  ListDivider(modifier = contentModifier.padding(vertical = 12.dp))
                }
                EpisodeRow(
                  item = episode,
                  index = index,
                  edgeToEdge = edgeToEdgeEpisodes,
                  playback = model.episodes.playback,
                )
              }
            }
          }
        }
      }
    }
  }

  @Composable
  private fun WithSinglePaneWidth(modifier: Modifier, content: @Composable (Dp?) -> Unit) {
    if (LocalShowPane.current) {
      Box(modifier) { content(null) }
    } else {
      BoxWithConstraints(modifier) { content(maxWidth) }
    }
  }

  @Composable
  private fun PodcastDetails(
    model: ShowContentPresenter.Model,
    modifier: Modifier,
  ) {
    val podcast = model.podcast
    val source = model.source
    CompositionLocalProvider(
      LocalAnimatedVisibilityScope provides
        (LocalShowParentVisibilityScope.current ?: LocalAnimatedVisibilityScope.current),
    ) {
      WithSinglePaneWidth(Modifier.fillMaxWidth()) { singlePaneWidth ->
        if (singlePaneWidth == null || singlePaneWidth / LocalDensity.current.fontScale >= 440.dp) {
          Row(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Box(Modifier.weight(if (LocalShowPane.current) 0.6f else 0.8f)) {
              PodcastArtwork(
                artworkUrl = podcast.artworkUrl,
                artworkId = podcast.id,
                modifier =
                  Modifier.podcastSharedElement(
                      podcastId = podcast.id,
                      source = source,
                      element = PodcastSharedElement.Artwork,
                    )
                    .testTag("show-artwork")
                    .widthIn(max = 240.dp)
                    .fillMaxWidth()
                    .aspectRatio(1f),
              )
            }
            Metadata(
              model = model,
              modifier = Modifier.weight(if (LocalShowPane.current) 1.4f else 1.2f),
            )
          }
        } else {
          Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            PodcastArtwork(
              artworkUrl = podcast.artworkUrl,
              artworkId = podcast.id,
              modifier =
                Modifier.podcastSharedElement(
                    podcastId = podcast.id,
                    source = source,
                    element = PodcastSharedElement.Artwork,
                  )
                  .testTag("show-artwork")
                  .widthIn(max = 320.dp)
                  .fillMaxWidth()
                  .aspectRatio(1f),
            )
            Metadata(model = model, modifier = Modifier.fillMaxWidth())
          }
        }
      }
    }
  }

  @Composable
  private fun Description(model: ShowContentPresenter.Model) {
    Text(
      text = model.podcast.description ?: stringResource(Res.string.no_description),
      modifier = Modifier.fillMaxWidth().padding(top = 16.dp).testTag("show-description"),
      style = AppTheme.typography.bodyLarge,
      color = AppTheme.colorScheme.onSurfaceVariant,
    )
  }

  @Composable
  private fun Metadata(
    model: ShowContentPresenter.Model,
    modifier: Modifier,
  ) {
    val podcast = model.podcast
    val source = model.source
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = podcast.title,
            modifier =
              Modifier.weight(weight = 1f, fill = false)
                .then(if (LocalShowPane.current) Modifier.animateContentSize() else Modifier)
                .podcastSharedElement(
                  podcastId = podcast.id,
                  source = source,
                  element = PodcastSharedElement.Title,
                )
                .testTag("show-title")
                .semantics {
                  heading()
                },
            style = AppTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
          )
          IconToggleButton(
            checked = model.descriptionExpanded,
            onCheckedChange = { model.onToggleDescription() },
            modifier = Modifier.testTag("show-info"),
          ) {
            Icon(
              imageVector = Icons.Outlined.Info,
              contentDescription =
                stringResource(
                  if (model.descriptionExpanded) {
                    Res.string.hide_description
                  } else {
                    Res.string.show_description
                  },
                ),
            )
          }
        }
        podcast.author?.let { author ->
          Text(
            text = author,
            modifier =
              Modifier.podcastSharedElement(
                  podcastId = podcast.id,
                  source = source,
                  element = PodcastSharedElement.Author,
                )
                .testTag("show-author"),
            style = AppTheme.typography.bodyLarge,
            color = AppTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      val buttonColor by
        animateColorAsState(
          targetValue =
            if (model.followed) {
              AppTheme.colorScheme.primaryContainer
            } else {
              AppTheme.colorScheme.primary
            },
        )
      val contentColor by
        animateColorAsState(
          targetValue =
            if (model.followed) {
              AppTheme.colorScheme.onPrimaryContainer
            } else {
              AppTheme.colorScheme.onPrimary
            },
        )
      Button(
        onClick = model.onToggleFollow,
        enabled = model.followEnabled,
        modifier = Modifier.widthIn(min = 180.dp).animateContentSize().testTag("show-follow"),
        colors =
          ButtonDefaults.buttonColors(containerColor = buttonColor, contentColor = contentColor),
        contentPadding =
          PaddingValues(horizontal = if (LocalShowPane.current) 12.dp else 24.dp, vertical = 12.dp),
      ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          key(model.podcast.id) { FollowIcon(followed = model.followed) }
          Spacer(Modifier.width(8.dp))
          AnimatedContent(targetState = model.followed, label = "Follow label") { followed ->
            Text(stringResource(if (followed) Res.string.following else Res.string.follow))
          }
        }
      }
    }
  }
}
