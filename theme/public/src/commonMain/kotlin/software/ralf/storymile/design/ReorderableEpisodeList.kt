package software.ralf.storymile.design

import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DensityMedium
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import software.ralf.storymile.theme.generated.resources.Res
import software.ralf.storymile.theme.generated.resources.queue_move_down
import software.ralf.storymile.theme.generated.resources.queue_move_up
import software.ralf.storymile.theme.generated.resources.queue_reorder

/**
 * Displays episodes in playback order. Supply a stable [key] for each episode and place the handle
 * inside [row]. Dragging the handle previews the new order. Dropping it calls [onReorder] with the
 * moved episode and the episode whose position it takes. Clicking the handle offers single moves.
 */
@Composable
fun <T> ReorderableEpisodeList(
  episodes: List<T>,
  key: (T) -> String,
  title: (T) -> String,
  onReorder: (T, T) -> Unit,
  modifier: Modifier = Modifier,
  state: LazyListState = rememberLazyListState(),
  contentPadding: PaddingValues = PaddingValues(0.dp),
  row:
    @Composable
    (index: Int, episode: T, reorderHandle: @Composable (Modifier, Color) -> Unit) -> Unit,
) {
  val drag = remember(state, episodes) { EpisodeQueueDrag(state) }
  val edge = with(LocalDensity.current) { 56.dp.toPx() }
  val preview = drag.preview(episodes)
  LaunchedEffect(drag, drag.key, edge) {
    if (drag.key != null) {
      drag.scrollNearEdges(edge)
    }
  }
  LaunchedEffect(drag, drag.awaitingSave) {
    if (drag.awaitingSave) {
      // Keep the preview until the saved order arrives or the wait expires.
      delay(1.seconds)
      drag.restoreSavedOrder()
    }
  }
  LazyColumn(modifier = modifier, state = state, contentPadding = contentPadding) {
    itemsIndexed(preview, key = { _, episode -> key(episode) }) { index, episode ->
      val episodeKey = key(episode)
      val isDragging = episodeKey == drag.key
      Column(
        Modifier.animateItem(
            fadeInSpec = null,
            placementSpec = if (isDragging) null else spring(),
            fadeOutSpec = tween(durationMillis = 150),
          )
          .zIndex(if (isDragging) 1f else 0f)
          .graphicsLayer { translationY = drag.offset(episodeKey) },
      ) {
        row(index, episode) { handleModifier, tint ->
          QueueReorderHandle(
            episodeKey = episodeKey,
            title = title(episode),
            modifier = handleModifier,
            tint = tint,
            drag = drag,
            onDrop = {
              drag.drop(episodeKey = episodeKey, episodes = episodes, onReorder = onReorder)
            },
            onMoveUp =
              preview.getOrNull(index - 1)?.let { target -> { onReorder(episode, target) } },
            onMoveDown =
              preview.getOrNull(index + 1)?.let { target -> { onReorder(episode, target) } },
          )
        }
      }
    }
  }
}

@Composable
private fun QueueReorderHandle(
  episodeKey: String,
  title: String,
  modifier: Modifier,
  tint: Color,
  drag: EpisodeQueueDrag,
  onDrop: () -> Unit,
  onMoveUp: (() -> Unit)?,
  onMoveDown: (() -> Unit)?,
) {
  val currentOnDrop by rememberUpdatedState(onDrop)
  var menuOpen by remember { mutableStateOf(false) }
  val canReorder = onMoveUp != null || onMoveDown != null
  Box {
    IconButton(
      onClick = {
        if (!drag.awaitingSave) {
          menuOpen = true
        }
      },
      enabled = canReorder,
      modifier =
        modifier.pointerInput(drag, canReorder) {
          if (canReorder) {
            // Start on vertical movement and keep sideways movement in the same drag.
            // Otherwise the parent sheet can take over the gesture before the episode is dropped.
            detectDragGestures(
              orientationLock = Orientation.Vertical,
              onDragStart = { _, _, _ -> drag.start(episodeKey) },
              onDragEnd = { currentOnDrop() },
              onDragCancel = { drag.cancel(episodeKey) },
              onDrag = { _, delta -> drag.dragBy(episodeKey = episodeKey, delta = delta.y) },
            )
          }
        },
    ) {
      Icon(
        imageVector = Icons.Rounded.DensityMedium,
        contentDescription = stringResource(Res.string.queue_reorder, title),
        tint = if (canReorder) tint else LocalContentColor.current,
      )
    }
    DropdownMenu(expanded = menuOpen && canReorder, onDismissRequest = { menuOpen = false }) {
      DropdownMenuItem(
        text = { Text(stringResource(Res.string.queue_move_up)) },
        enabled = onMoveUp != null,
        onClick = {
          menuOpen = false
          onMoveUp?.invoke()
        },
      )
      DropdownMenuItem(
        text = { Text(stringResource(Res.string.queue_move_down)) },
        enabled = onMoveDown != null,
        onClick = {
          menuOpen = false
          onMoveDown?.invoke()
        },
      )
    }
  }
}
