package software.ralf.storymile.downloads

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import software.ralf.storymile.coil.PodcastArtwork
import software.ralf.storymile.design.LibraryEpisodeRow
import software.ralf.storymile.design.ListDivider
import software.ralf.storymile.downloads.DownloadRepository.Download
import software.ralf.storymile.downloads.DownloadRepository.Status
import software.ralf.storymile.downloads.DownloadsPresenterImpl.Page
import software.ralf.storymile.downloads.impl.generated.resources.Res
import software.ralf.storymile.downloads.impl.generated.resources.download_cancel
import software.ralf.storymile.downloads.impl.generated.resources.download_delete
import software.ralf.storymile.downloads.impl.generated.resources.download_invalid
import software.ralf.storymile.downloads.impl.generated.resources.download_network_error
import software.ralf.storymile.downloads.impl.generated.resources.download_paused
import software.ralf.storymile.downloads.impl.generated.resources.download_retry
import software.ralf.storymile.downloads.impl.generated.resources.download_retrying
import software.ralf.storymile.downloads.impl.generated.resources.download_storage_error
import software.ralf.storymile.downloads.impl.generated.resources.download_storage_full
import software.ralf.storymile.downloads.impl.generated.resources.download_waiting
import software.ralf.storymile.downloads.impl.generated.resources.download_waiting_network
import software.ralf.storymile.downloads.impl.generated.resources.download_waiting_storage
import software.ralf.storymile.downloads.impl.generated.resources.download_waiting_wifi
import software.ralf.storymile.downloads.impl.generated.resources.downloading
import software.ralf.storymile.downloads.impl.generated.resources.downloading_with_size
import software.ralf.storymile.episodedetails.EpisodeListDetailLayout
import software.ralf.storymile.episodedetails.EpisodeSharedElement
import software.ralf.storymile.episodedetails.durationText
import software.ralf.storymile.episodedetails.episodeSharedElement
import software.ralf.storymile.presenternavigation.LocalEntryCovered
import software.ralf.storymile.theme.AppTheme

private val sizeFormatter = DownloadSizeFormatter()

/** Keep the newest requests first, even as transfers finish out of order. */
@Composable
internal fun DownloadsList(model: Page) {
  val state = rememberLazyListState()
  // The preview reverts to the first row on Back. Keep the actual source through the reverse
  // transition, including a canceled preview or a change from two panes to one.
  val source = rememberSaveable { mutableStateOf<Long?>(null) }
  if (LocalEntryCovered.current) {
    // A hidden list cannot measure new rows. Restore the saved index and offset on return.
    val original = remember { model.downloads }
    if (original != model.downloads) {
      DisposableEffect(state) {
        val index = state.firstVisibleItemIndex
        val offset = state.firstVisibleItemScrollOffset
        onDispose { state.requestScrollToItem(index = index, scrollOffset = offset) }
      }
      return
    }
  }
  // Keep row callbacks stable while dispatching actions to the current page.
  val current by rememberUpdatedState(model)
  val select = remember {
    { id: Long ->
      source.value = id
      current.onSelect(id)
    }
  }
  val cancel = remember { { id: Long -> current.onCancel(id) } }
  val delete = remember { { id: Long -> current.onDelete(id) } }
  val retry: (Long) -> Unit = remember { { id -> current.onRetry?.invoke(id) } }
  EpisodeListDetailLayout(loading = false, detail = model.preview) { modifier, showSelection ->
    BoxWithConstraints(modifier) {
      val compact = maxWidth / LocalDensity.current.fontScale < 400.dp
      LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("downloads-list"),
        state = state,
        contentPadding = PaddingValues(vertical = 16.dp),
      ) {
        itemsIndexed(model.downloads, key = { _, row -> row.id }) { index, row ->
          Column(Modifier.animateItem()) {
            if (index > 0) {
              ListDivider(Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
            }
            DownloadRow(
              row = row,
              source = source,
              index = index,
              enabled = model.enabled,
              onSelect = select,
              onDelete = delete,
              onRetry = retry.takeIf { model.onRetry != null },
              onCancel = cancel,
              compact = compact,
              selected = if (showSelection) model.previewId == row.id else null,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun DownloadRow(
  row: Download,
  source: State<Long?>,
  index: Int,
  enabled: Boolean,
  onSelect: (Long) -> Unit,
  onDelete: (Long) -> Unit,
  onRetry: ((Long) -> Unit)?,
  onCancel: (Long) -> Unit,
  compact: Boolean,
  selected: Boolean?,
) {
  val id = row.id
  val complete = row.status is Status.Complete
  val retry = onRetry.takeIf { row.status is Status.Failed }
  val details = row.episode
  val key = details.episodeKey
  // Unmatched rows have no reason to subscribe to navigation or shared transition scopes.
  val shared = selected == null && source.value == id
  val text = if (selected == null) Modifier.clipToBounds() else Modifier
  LibraryEpisodeRow(
    title = details.episode.title,
    podcastTitle = details.podcastTitle,
    duration = row.subtitle(enabled),
    compact = compact,
    selected = selected,
    onClick = { onSelect(id) },
    modifier = Modifier.testTag("downloads-episode-$index"),
    titleModifier =
      if (shared) Modifier.episodeSharedElement(key, EpisodeSharedElement.Title) else text,
    subtitleModifier =
      if (shared) Modifier.episodeSharedElement(key, EpisodeSharedElement.Subtitle) else text,
    artwork = { size ->
      PodcastArtwork(
        artworkUrl = details.artworkUrl,
        modifier =
          if (shared) Modifier.episodeSharedElement(key, EpisodeSharedElement.Artwork).then(size)
          else size,
      )
    },
  ) { color ->
    DownloadActions(
      id = id,
      title = details.episode.title,
      complete = complete,
      index = index,
      onDelete = onDelete,
      onRetry = retry,
      onCancel = onCancel,
      tint = color,
    )
  }
  val transfer = row.status as? Status.Downloading ?: return
  val bar = Modifier.fillMaxWidth().padding(horizontal = 8.dp).testTag("downloads-progress-$index")
  val total = transfer.total
  if (total == null || total <= 0) {
    LinearProgressIndicator(modifier = bar)
  } else {
    LinearProgressIndicator(progress = { transfer.bytes.toFloat() / total }, modifier = bar)
  }
}

@Composable
private fun Download.subtitle(enabled: Boolean): String =
  when (val current = status) {
    is Status.Waiting -> current.waitingLabel(enabled)
    is Status.Downloading -> {
      // Only the progress bar changes as bytes arrive.
      val total = current.total
      if (total == null || total <= 0) {
        stringResource(Res.string.downloading)
      } else {
        stringResource(Res.string.downloading_with_size, sizeFormatter.format(total))
      }
    }
    is Status.Complete ->
      listOfNotNull(episode.episode.durationText(), sizeFormatter.format(current.byteCount))
        .joinToString(" · ")
    is Status.Failed ->
      stringResource(
        when (current.reason) {
          DownloadFailure.INSUFFICIENT_STORAGE -> Res.string.download_storage_full
          DownloadFailure.NETWORK -> Res.string.download_network_error
          DownloadFailure.INVALID_RESPONSE -> Res.string.download_invalid
          DownloadFailure.STORAGE -> Res.string.download_storage_error
        },
      )
  }

@Composable
private fun Status.Waiting.waitingLabel(enabled: Boolean): String {
  if (!enabled) {
    return stringResource(Res.string.download_paused)
  }
  return when (this) {
    Status.WaitingForWifi -> stringResource(Res.string.download_waiting_wifi)
    Status.WaitingForNetwork -> stringResource(Res.string.download_waiting_network)
    Status.WaitingForStorage -> stringResource(Res.string.download_waiting_storage)
    is Status.Retrying -> stringResource(Res.string.download_retrying)
    Status.Pending -> stringResource(Res.string.download_waiting)
  }
}

@Composable
private fun DownloadActions(
  id: Long,
  title: String,
  complete: Boolean,
  index: Int,
  onDelete: (Long) -> Unit,
  onRetry: ((Long) -> Unit)?,
  onCancel: (Long) -> Unit,
  tint: Color,
) {
  Row {
    if (complete) {
      IconButton(
        onClick = { onDelete(id) },
        modifier = Modifier.testTag("downloads-delete-$index"),
      ) {
        Icon(Icons.Outlined.Delete, stringResource(Res.string.download_delete, title), tint = tint)
      }
    } else {
      if (onRetry != null) {
        IconButton(
          onClick = { onRetry.invoke(id) },
          modifier = Modifier.testTag("downloads-retry-$index"),
        ) {
          Icon(
            Icons.Filled.Refresh,
            stringResource(Res.string.download_retry, title),
            tint = AppTheme.colorScheme.primary,
          )
        }
      }
      IconButton(
        onClick = { onCancel(id) },
        modifier = Modifier.testTag("downloads-cancel-$index"),
      ) {
        Icon(Icons.Filled.Close, stringResource(Res.string.download_cancel, title), tint = tint)
      }
    }
  }
}
