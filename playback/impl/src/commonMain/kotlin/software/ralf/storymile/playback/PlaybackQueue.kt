package software.ralf.storymile.playback

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import software.ralf.storymile.coil.PodcastArtwork
import software.ralf.storymile.design.LibraryEpisodeRow
import software.ralf.storymile.design.ReorderableEpisodeList
import software.ralf.storymile.episodedetails.EpisodeListMetadata
import software.ralf.storymile.playback.PlaybackPresenterImpl.PlayerModel
import software.ralf.storymile.player.EpisodeListPlayback
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.podcast.EpisodeSnapshot

/** Opens at the height of the queue, capped by the available window height. */
@Composable
internal fun PlaybackQueueSheet(
  player: PlayerModel,
  listState: LazyListState,
  onClose: () -> Unit,
) {
  PlaybackModalBottomSheet(
    onDismissRequest = onClose,
    modifier = Modifier.testTag("playback-queue-sheet"),
  ) {
    Column(
      Modifier.fillMaxWidth()
        .nestedScroll(PlaybackListOverscroll)
        // Keep drags that start in the queue from transferring to the sheet handle.
        .draggable(state = rememberDraggableState {}, orientation = Orientation.Vertical),
    ) {
      PlaybackListHeader(panel = PlaybackOptions.Panel.QUEUE, onClose = null)
      PlaybackQueue(
        episodes = player.queuedEpisodes,
        playback = player.listPlayback,
        downloadedEpisodes = player.downloadedEpisodes,
        currentEpisode = player.currentEpisode,
        onEpisode = { episode ->
          player.onEpisode(episode)
          onClose()
        },
        onReorder = player.onReorder,
        listState = listState,
      )
    }
  }
}

/** The sheet and the side pane share the same list, scroll position, and reorder actions. */
@Composable
internal fun PlaybackQueue(
  episodes: List<EpisodeSnapshot>,
  playback: EpisodeListPlayback?,
  downloadedEpisodes: Set<EpisodeKey>,
  currentEpisode: EpisodeSnapshot,
  onEpisode: (EpisodeSnapshot) -> Unit,
  onReorder: (EpisodeSnapshot, EpisodeSnapshot) -> Unit,
  listState: LazyListState,
) {
  BoxWithConstraints {
    val compact = maxWidth / LocalDensity.current.fontScale < 400.dp
    ReorderableEpisodeList(
      episodes = episodes,
      key = { it.episodeKey.encode() },
      title = { it.episode.title },
      onReorder = onReorder,
      state = listState,
      contentPadding = playbackListPadding,
    ) { index, entry, reorderHandle ->
      val current = entry.episodeKey == currentEpisode.episodeKey
      QueueEpisodeRow(
        entry = entry,
        playback = playback,
        isDownloaded = entry.episodeKey in downloadedEpisodes,
        compact = compact,
        current = current,
        onClick = { onEpisode(entry) },
        modifier = Modifier.testTag("playback-option-episode-$index"),
      ) { tint ->
        reorderHandle?.invoke(Modifier.testTag("playback-queue-reorder-$index"), tint)
      }
    }
  }
}

/** Selection follows the queue entry even when the player is paused. */
@Composable
private fun QueueEpisodeRow(
  entry: EpisodeSnapshot,
  playback: EpisodeListPlayback?,
  isDownloaded: Boolean,
  compact: Boolean,
  current: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  actions: @Composable (Color) -> Unit,
) {
  LibraryEpisodeRow(
    title = entry.episode.title,
    podcastTitle = entry.podcastTitle,
    metadata = { color ->
      EpisodeListMetadata(
        episode = entry,
        playback = playback,
        compact = compact,
        color = color,
        isDownloaded = isDownloaded,
      )
    },
    compact = compact,
    selected = if (current) true else null,
    onClick = onClick,
    modifier = modifier,
    artwork = { size -> PodcastArtwork(artworkUrl = entry.artworkUrl, modifier = size) },
    actions = actions,
  )
}
