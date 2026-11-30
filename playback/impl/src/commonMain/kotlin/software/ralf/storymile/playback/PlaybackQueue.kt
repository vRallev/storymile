package software.ralf.storymile.playback

import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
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

/** Wraps short queues to their content and leaves long queues scrollable above the player. */
@Composable
internal fun PlaybackQueueSheet(
  player: PlayerModel,
  listState: LazyListState,
  onClose: () -> Unit,
  maxHeight: Dp,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val scope = rememberCoroutineScope()
  ModalBottomSheet(
    onDismissRequest = onClose,
    sheetState = sheetState,
    // A queue can reach its scroll limit while a row is still being dragged.
    // Let only the top grabber start a swipe to dismiss the sheet.
    sheetGesturesEnabled = false,
    dragHandle = {
      QueueSheetDragHandle {
        scope.launch {
          sheetState.hide()
          onClose()
        }
      }
    },
    modifier = Modifier.testTag("playback-queue-sheet"),
    containerColor = AppTheme.colorScheme.surfaceContainerLow,
  ) {
    PlaybackQueue(
      player = player,
      listState = listState,
      onClose = onClose,
      modifier = Modifier.fillMaxWidth().heightIn(max = maxHeight * 0.72f),
    )
  }
}

/** A downward swipe on the grabber dismisses the sheet on release. */
@Composable
private fun QueueSheetDragHandle(onDismiss: () -> Unit) {
  val dismissSheet by rememberUpdatedState(onDismiss)
  BottomSheetDefaults.DragHandle(
    modifier =
      Modifier.pointerInput(Unit) {
          val dismissDistance = 56.dp.toPx()
          var distance = 0f
          detectVerticalDragGestures(
            onDragStart = { distance = 0f },
            onVerticalDrag = { _, delta -> distance += delta },
            onDragEnd = {
              if (distance >= dismissDistance) {
                dismissSheet()
              }
            },
          )
        }
        .semantics {
          dismiss {
            dismissSheet()
            true
          }
        },
  )
}

/** The sheet and the side pane share the same list, scroll position, and reorder actions. */
@Composable
internal fun PlaybackQueue(
  player: PlayerModel,
  listState: LazyListState,
  onClose: () -> Unit,
  modifier: Modifier = Modifier,
  focusCloseButton: Boolean = false,
) {
  BoxWithConstraints(modifier) {
    val closeFocus = remember { FocusRequester() }
    if (focusCloseButton) {
      // Resizing can dismiss a modal sheet and leave focus outside the expanded player.
      LaunchedEffect(Unit) { closeFocus.requestFocus() }
    }
    val compact = maxWidth / LocalDensity.current.fontScale < 400.dp
    Column {
      Row(
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = stringResource(Res.string.queue),
          style = AppTheme.typography.headlineSmall,
          modifier = Modifier.weight(1f).semantics { heading() },
        )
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
      ReorderableEpisodeList(
        episodes = player.queuedEpisodes,
        // Length-prefix the feed to keep IDs unique even when either part contains a separator.
        key = { "${it.feedUrl.length}:${it.feedUrl}${it.episode.id}" },
        title = { it.episode.title },
        onReorder = player.onReorder,
        state = listState,
        contentPadding = PaddingValues(start = 12.dp, end = 8.dp, bottom = 16.dp),
      ) { index, entry, reorderHandle ->
        val current = entry.episodeKey == player.currentEpisode.episodeKey
        QueueEpisodeRow(
          entry = entry,
          compact = compact,
          current = current,
          onClick = {
            player.onEpisode(entry)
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
