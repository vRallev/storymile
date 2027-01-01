package software.ralf.storymile.libraryqueue

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import software.ralf.storymile.coil.PodcastArtwork
import software.ralf.storymile.design.LibraryEpisodeRow
import software.ralf.storymile.design.ListDivider
import software.ralf.storymile.design.ReorderableEpisodeList
import software.ralf.storymile.episodedetails.EpisodeListMetadata
import software.ralf.storymile.episodedetails.EpisodeSharedElement
import software.ralf.storymile.episodedetails.episodeSharedElement
import software.ralf.storymile.library.queue.impl.generated.resources.Res
import software.ralf.storymile.library.queue.impl.generated.resources.library_queue_remove
import software.ralf.storymile.player.EpisodeListPlayback
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.theme.AppTheme

@Composable
internal fun LibraryQueueList(
  episodes: List<EpisodeSnapshot>,
  playback: EpisodeListPlayback?,
  downloadedEpisodes: Set<EpisodeKey>,
  selectedEpisodeKey: EpisodeKey?,
  onSelect: (EpisodeSnapshot) -> Unit,
  onReorder: (EpisodeSnapshot, EpisodeSnapshot) -> Unit,
  onRemove: (EpisodeSnapshot) -> Unit,
  state: LazyListState,
  modifier: Modifier = Modifier,
) {
  BoxWithConstraints(modifier) {
    val scaledWidth = maxWidth / LocalDensity.current.fontScale
    val compact = scaledWidth < 400.dp
    // Keep both 48 dp touch targets without squeezing the date or the playback label.
    val stackActions = maxWidth < 324.dp || scaledWidth < 300.dp
    ReorderableEpisodeList(
      episodes = episodes,
      key = { it.episodeKey.encode() },
      title = { it.episode.title },
      onReorder = onReorder,
      modifier = Modifier.fillMaxSize().testTag("library-queue-list"),
      state = state,
      contentPadding = PaddingValues(vertical = 16.dp),
    ) { index, episode, reorderHandle ->
      if (index > 0) {
        ListDivider(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
      }
      QueueEpisodeRow(
        details = episode,
        playback = playback,
        isDownloaded = episode.episodeKey in downloadedEpisodes,
        index = index,
        compact = compact,
        stackActions = stackActions,
        selected = selectedEpisodeKey?.let { it == episode.episodeKey },
        onSelect = { onSelect(episode) },
        reorderHandle = reorderHandle,
        onRemove = { onRemove(episode) },
        modifier = Modifier.testTag("library-queue-episode-$index"),
      )
    }
  }
}

@Composable
private fun QueueEpisodeRow(
  details: EpisodeSnapshot,
  playback: EpisodeListPlayback?,
  isDownloaded: Boolean,
  index: Int,
  compact: Boolean,
  stackActions: Boolean,
  selected: Boolean?,
  onSelect: () -> Unit,
  reorderHandle: (@Composable (Modifier, Color) -> Unit)?,
  onRemove: () -> Unit,
  modifier: Modifier,
) {
  LibraryEpisodeRow(
    title = details.episode.title,
    podcastTitle = details.podcastTitle,
    compact = compact,
    selected = selected,
    onClick = onSelect,
    modifier = modifier,
    titleModifier =
      Modifier.episodeSharedElement(details.episodeKey, EpisodeSharedElement.Title)
        .testTag("library-queue-title-$index"),
    subtitleModifier =
      Modifier.episodeSharedElement(details.episodeKey, EpisodeSharedElement.Subtitle)
        .testTag("library-queue-subtitle-$index"),
    metadata = { color ->
      EpisodeListMetadata(
        episode = details,
        playback = playback,
        compact = compact,
        color = color,
        isDownloaded = isDownloaded,
        durationModifier = {
          Modifier.episodeSharedElement(details.episodeKey, EpisodeSharedElement.Duration)
            .testTag("library-queue-duration-$index")
        },
      )
    },
    artwork = { size ->
      PodcastArtwork(
        artworkUrl = details.artworkUrl,
        modifier =
          Modifier.episodeSharedElement(details.episodeKey, EpisodeSharedElement.Artwork)
            .testTag("library-queue-artwork-$index")
            .then(size),
      )
    },
  ) { metadataColor ->
    val actions: @Composable () -> Unit = {
      if (reorderHandle != null) {
        reorderHandle(Modifier.testTag("library-queue-reorder-$index"), metadataColor)
        if (!compact && !stackActions) {
          VerticalDivider(
            modifier = Modifier.height(32.dp),
            color = AppTheme.colorScheme.outlineVariant,
          )
        }
      }
      IconButton(
        onClick = onRemove,
        modifier = Modifier.testTag("library-queue-remove-$index"),
      ) {
        Icon(
          imageVector = Icons.Filled.Close,
          contentDescription =
            stringResource(Res.string.library_queue_remove, details.episode.title),
          tint = metadataColor,
        )
      }
    }
    if (stackActions && reorderHandle != null) {
      Column { actions() }
    } else {
      Row(verticalAlignment = Alignment.CenterVertically) { actions() }
    }
  }
}
