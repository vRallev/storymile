package software.ralf.storymile.playback

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircleOutline
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import software.ralf.storymile.downloads.DownloadRepository.Status
import software.ralf.storymile.downloads.EpisodeDownloadAction
import software.ralf.storymile.playback.impl.generated.resources.Res
import software.ralf.storymile.playback.impl.generated.resources.cancel_download
import software.ralf.storymile.playback.impl.generated.resources.cancel_offline_download
import software.ralf.storymile.playback.impl.generated.resources.cancel_storage_download
import software.ralf.storymile.playback.impl.generated.resources.cancel_wifi_download
import software.ralf.storymile.playback.impl.generated.resources.download
import software.ralf.storymile.playback.impl.generated.resources.download_with_plus
import software.ralf.storymile.playback.impl.generated.resources.downloaded
import software.ralf.storymile.playback.impl.generated.resources.retry_download
import software.ralf.storymile.playback.impl.generated.resources.retry_download_now
import software.ralf.storymile.playback.impl.generated.resources.retrying_download
import software.ralf.storymile.theme.AppTheme

/** Tapping the checkmark confirms the download without changing the saved file. */
@Composable
internal fun PlaybackDownloadButton(action: EpisodeDownloadAction, modifier: Modifier = Modifier) {
  val status = action.status
  val label =
    when (status) {
      null -> Res.string.download
      Status.WaitingForWifi -> Res.string.cancel_wifi_download
      Status.WaitingForNetwork -> Res.string.cancel_offline_download
      Status.WaitingForStorage -> Res.string.cancel_storage_download
      is Status.Retrying ->
        if (status.canRetryNow) Res.string.retry_download_now else Res.string.retrying_download
      Status.Pending,
      is Status.Downloading -> Res.string.cancel_download
      is Status.Failed -> Res.string.retry_download
      is Status.Complete -> Res.string.downloaded
    }
  val description =
    stringResource(if (action.requiresPlus) Res.string.download_with_plus else label)
  val button = modifier.testTag("playback-download").semantics { contentDescription = description }
  if (status is Status.Complete) {
    PlaybackOptions.TapHint(description) { showHint ->
      DownloadToggle(status = status, onClick = showHint, modifier = button)
    }
  } else {
    DownloadToggle(status = status, onClick = action.onClick, modifier = button)
  }
}

@Composable
private fun DownloadToggle(status: Status?, onClick: (() -> Unit)?, modifier: Modifier) {
  IconToggleButton(
    checked = status is Status.Complete,
    enabled = onClick != null,
    onCheckedChange = { onClick?.invoke() },
    modifier = modifier,
  ) {
    Box(contentAlignment = Alignment.Center) {
      Icon(
        imageVector =
          when (status) {
            null -> Icons.Outlined.DownloadForOffline
            is Status.Failed,
            is Status.Retrying -> Icons.Outlined.Refresh
            is Status.Waiting,
            is Status.Downloading -> Icons.Outlined.Cancel
            is Status.Complete -> Icons.Default.CheckCircleOutline
          },
        contentDescription = null,
        modifier = Modifier.size(if (status is Status.Downloading) 22.dp else 30.dp),
        tint =
          if (status is Status.Complete) {
            AppTheme.colorScheme.primary
          } else {
            LocalContentColor.current
          },
      )
      if (status is Status.Downloading) {
        TransferProgress(status)
      }
    }
  }
}

@Composable
private fun TransferProgress(status: Status.Downloading) {
  val total = status.total
  if (total != null && total > 0) {
    CircularProgressIndicator(
      progress = { (status.bytes.toFloat() / total).coerceIn(0f, 1f) },
      modifier = Modifier.size(30.dp),
      strokeWidth = 2.dp,
    )
  } else {
    CircularProgressIndicator(modifier = Modifier.size(30.dp), strokeWidth = 2.dp)
  }
}
