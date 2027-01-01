package software.ralf.storymile.podcastshows

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import software.ralf.storymile.coil.PodcastArtwork
import software.ralf.storymile.design.EpisodeArtworkAndDetails
import software.ralf.storymile.design.ListDivider
import software.ralf.storymile.episodedetails.EpisodeListMetadata
import software.ralf.storymile.episodedetails.EpisodeSharedElement
import software.ralf.storymile.episodedetails.LocalEpisodeDetailsPane
import software.ralf.storymile.episodedetails.descriptionText
import software.ralf.storymile.episodedetails.episodeSharedElement
import software.ralf.storymile.player.EpisodeListPlayback
import software.ralf.storymile.podcast.shows.generated.resources.Res
import software.ralf.storymile.podcast.shows.generated.resources.episodes_error
import software.ralf.storymile.podcast.shows.generated.resources.loading_episodes
import software.ralf.storymile.podcast.shows.generated.resources.no_episodes
import software.ralf.storymile.podcast.shows.generated.resources.play_episode
import software.ralf.storymile.podcast.shows.generated.resources.retry
import software.ralf.storymile.theme.AppTheme

/** Renders a small episode group and its status inside an existing scroll container. */
@Composable
fun Episodes(
  title: String?,
  model: EpisodesModel,
  modifier: Modifier,
  edgeToEdge: Boolean = false,
) {
  val contentModifier = Modifier.padding(horizontal = if (edgeToEdge) 16.dp else 0.dp)
  Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
    if (title != null) {
      EpisodesHeading(title, contentModifier)
    }
    EpisodesStatus(model, contentModifier)
    model.episodes.forEachIndexed { index, episode ->
      if (index > 0) {
        ListDivider(modifier = contentModifier)
      }
      key(episode.key) {
        EpisodeRow(
          item = episode,
          index = index,
          edgeToEdge = edgeToEdge,
          playback = model.playback,
        )
      }
    }
  }
}

/** Renders a heading for an episode group. */
@Composable
fun EpisodesHeading(title: String, modifier: Modifier = Modifier) {
  Text(
    text = title,
    modifier = modifier.semantics { heading() },
    style = AppTheme.typography.titleLarge,
    fontWeight = FontWeight.SemiBold,
  )
}

/** Shows loading, retry, or empty content for an episode list. */
@Composable
fun EpisodesStatus(model: EpisodesModel, modifier: Modifier = Modifier) {
  Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    if (model.loading) {
      Row(
        Modifier.testTag("episodes-loading"),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        CircularProgressIndicator(Modifier.size(24.dp))
        Text(stringResource(Res.string.loading_episodes), style = AppTheme.typography.bodyMedium)
      }
    }
    if (model.failed) {
      Text(
        stringResource(Res.string.episodes_error),
        modifier = Modifier.testTag("episodes-error"),
        style = AppTheme.typography.bodyMedium,
      )
      TextButton(onClick = model.onRetry, modifier = Modifier.testTag("episodes-retry")) {
        Text(stringResource(Res.string.retry))
      }
    } else if (!model.loading && model.episodes.isEmpty()) {
      Text(
        stringResource(Res.string.no_episodes),
        modifier = Modifier.testTag("episodes-empty"),
        style = AppTheme.typography.bodyMedium,
        color = AppTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

/** Renders one episode. Use [index] for its position within the current list. */
@Composable
fun EpisodeRow(
  item: EpisodesModel.Episode,
  index: Int,
  edgeToEdge: Boolean = false,
  playback: EpisodeListPlayback? = null,
) {
  val details = item.details
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clip(if (edgeToEdge) RectangleShape else RoundedCornerShape(16.dp))
        .clickable(onClick = item.onClick)
        .testTag("episode-$index")
        .padding(
          horizontal = if (edgeToEdge) 16.dp else 8.dp,
          vertical = if (edgeToEdge) 4.dp else 8.dp,
        ),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    // Keep each short label at its own width while the pane moves. Longer text can
    // still wrap at the available width without forcing every sibling to reflow.
    val label = if (LocalEpisodeDetailsPane.current) Modifier.width(IntrinsicSize.Max) else Modifier
    EpisodeArtworkAndDetails(
      artworkSize = 56.dp,
      artwork = { size ->
        PodcastArtwork(
          artworkUrl = details.artworkUrl,
          modifier =
            Modifier.episodeSharedElement(details.episodeKey, EpisodeSharedElement.Artwork)
              .testTag("episode-artwork-$index")
              .then(size),
        )
      },
      spacing = 4.dp,
      titleSize = AppTheme.typography.titleSmall.fontSize,
    ) { titleLayout ->
      Text(
        text = details.episode.title,
        modifier =
          titleLayout
            .then(label)
            .episodeSharedElement(details.episodeKey, EpisodeSharedElement.Title)
            .testTag("episode-title-$index"),
        style = AppTheme.typography.titleSmall.copy(textMotion = TextMotion.Animated),
      )
      Text(
        text = details.podcastTitle,
        modifier =
          label
            .episodeSharedElement(details.episodeKey, EpisodeSharedElement.Subtitle)
            .testTag("episode-subtitle-$index"),
        style = AppTheme.typography.bodySmall.copy(textMotion = TextMotion.Animated),
        color = AppTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      EpisodeListMetadata(
        episode = details,
        playback = playback,
        compact = true,
        color = AppTheme.colorScheme.onSurfaceVariant,
        durationModifier = {
          Modifier.episodeSharedElement(details.episodeKey, EpisodeSharedElement.Duration)
            .testTag("episode-duration-$index")
        },
      )
      val description = details.episode.descriptionText()
      if (description.isNotBlank()) {
        Text(
          text = description,
          modifier =
            label
              .episodeSharedElement(details.episodeKey, EpisodeSharedElement.Description)
              .testTag("episode-description-$index"),
          style = AppTheme.typography.bodyMedium.copy(textMotion = TextMotion.Animated),
          color = AppTheme.colorScheme.onSurfaceVariant,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
    FilledIconButton(
      onClick = item.onPlay,
      modifier =
        Modifier.episodeSharedElement(details.episodeKey, EpisodeSharedElement.Play)
          .testTag("episode-play-$index"),
    ) {
      Icon(Icons.Filled.PlayArrow, stringResource(Res.string.play_episode, details.episode.title))
    }
  }
}
