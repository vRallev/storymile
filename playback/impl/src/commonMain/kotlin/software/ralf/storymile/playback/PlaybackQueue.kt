package software.ralf.storymile.playback

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import software.ralf.storymile.coil.PodcastArtwork
import software.ralf.storymile.design.LibraryEpisodeRow
import software.ralf.storymile.design.ReorderableEpisodeList
import software.ralf.storymile.playback.PlaybackPresenterImpl.PlayerModel
import software.ralf.storymile.playback.impl.generated.resources.Res
import software.ralf.storymile.playback.impl.generated.resources.close
import software.ralf.storymile.playback.impl.generated.resources.now_playing
import software.ralf.storymile.playback.impl.generated.resources.now_playing_duration
import software.ralf.storymile.playback.impl.generated.resources.queue
import software.ralf.storymile.playback.impl.generated.resources.queue_minutes
import software.ralf.storymile.playback.impl.generated.resources.queue_seconds
import software.ralf.storymile.podcast.QueuedEpisode
import software.ralf.storymile.theme.AppTheme

/** Opens at the height of the queue, capped by the available window height. */
@Composable
internal fun PlaybackQueueSheet(
  player: PlayerModel,
  listState: LazyListState,
  onClose: () -> Unit,
) {
  PlaybackModalBottomSheet(
    onDismissRequest = onClose,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    modifier = Modifier.testTag("playback-queue-sheet"),
  ) {
    PlaybackQueue(
      episodes = player.queuedEpisodes,
      currentEpisode = player.currentEpisode,
      onEpisode = player.onEpisode,
      onReorder = player.onReorder,
      listState = listState,
      onClose = onClose,
      modifier =
        Modifier.fillMaxWidth()
          .nestedScroll(QueueSheetScroll)
          // Keep drags that start in the queue from transferring to the sheet handle.
          .draggable(state = rememberDraggableState {}, orientation = Orientation.Vertical),
    )
  }
}

/** Keeps leftover downward scrolling in the queue when the list reaches its upper boundary. */
private object QueueSheetScroll : NestedScrollConnection {
  override fun onPostScroll(
    consumed: Offset,
    available: Offset,
    source: NestedScrollSource,
  ): Offset = Offset(x = 0f, y = available.y.coerceAtLeast(0f))

  override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
    Velocity(x = 0f, y = available.y.coerceAtLeast(0f))
}

/** The sheet and the side pane share the same list, scroll position, and reorder actions. */
@Composable
internal fun PlaybackQueue(
  episodes: List<QueuedEpisode>,
  currentEpisode: QueuedEpisode,
  onEpisode: (QueuedEpisode) -> Unit,
  onReorder: (QueuedEpisode, QueuedEpisode) -> Unit,
  listState: LazyListState,
  onClose: () -> Unit,
  modifier: Modifier = Modifier,
  showCloseButton: Boolean = false,
) {
  BoxWithConstraints(modifier) {
    val compact = maxWidth / LocalDensity.current.fontScale < 400.dp
    Column {
      Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 20.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = stringResource(Res.string.queue),
          style = AppTheme.typography.headlineSmall,
          modifier = Modifier.weight(1f).semantics { heading() },
        )
        if (showCloseButton) {
          val closeFocus = remember { FocusRequester() }
          // Resizing can dismiss a modal sheet and leave focus outside the expanded player.
          LaunchedEffect(Unit) { closeFocus.requestFocus() }
          IconButton(
            onClick = onClose,
            modifier = Modifier.focusRequester(closeFocus).testTag("playback-queue-close"),
          ) {
            Icon(
              imageVector = Icons.Default.Close,
              contentDescription = stringResource(Res.string.close),
            )
          }
        }
      }
      ReorderableEpisodeList(
        episodes = episodes,
        // Length-prefix the feed to keep IDs unique even when either part contains a separator.
        key = { "${it.feedUrl.length}:${it.feedUrl}${it.episode.id}" },
        title = { it.episode.title },
        onReorder = onReorder,
        state = listState,
        contentPadding = PaddingValues(start = 12.dp, end = 8.dp, bottom = 16.dp),
      ) { index, entry, reorderHandle ->
        val current = entry.episodeKey == currentEpisode.episodeKey
        QueueEpisodeRow(
          entry = entry,
          compact = compact,
          current = current,
          onClick = {
            onEpisode(entry)
            onClose()
          },
          modifier = Modifier.testTag("playback-option-episode-$index"),
        ) { tint ->
          reorderHandle(Modifier.testTag("playback-queue-reorder-$index"), tint)
        }
      }
    }
  }
}

/** Keeps the playback status beside the duration so long titles retain the row's width. */
@Composable
private fun QueueEpisodeRow(
  entry: QueuedEpisode,
  compact: Boolean,
  current: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  actions: @Composable (Color) -> Unit,
) {
  val duration =
    entry.episode.duration?.let {
      if (it.inWholeMinutes > 0) {
        stringResource(Res.string.queue_minutes, it.inWholeMinutes)
      } else {
        stringResource(Res.string.queue_seconds, it.inWholeSeconds)
      }
    }
  LibraryEpisodeRow(
    title = entry.episode.title,
    podcastTitle = entry.podcastTitle,
    duration =
      when {
        !current -> duration
        duration == null -> stringResource(Res.string.now_playing)
        else -> stringResource(Res.string.now_playing_duration, duration)
      },
    compact = compact,
    selected = if (current) true else null,
    onClick = onClick,
    modifier = modifier,
    artwork = { size -> PodcastArtwork(artworkUrl = entry.artworkUrl, modifier = size) },
    actions = actions,
  )
}
