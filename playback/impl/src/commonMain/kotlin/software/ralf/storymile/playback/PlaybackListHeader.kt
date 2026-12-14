package software.ralf.storymile.playback

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import software.ralf.storymile.playback.impl.generated.resources.Res
import software.ralf.storymile.playback.impl.generated.resources.close
import software.ralf.storymile.theme.AppTheme

/** Aligns both lists under the pane header. The queue sheet uses the same margins. */
internal val playbackListPadding = PaddingValues(start = 12.dp, end = 8.dp, bottom = 16.dp)

/** Gives the queue and chapter list the same heading and keyboard dismissal target. */
@Composable
internal fun PlaybackListHeader(panel: PlaybackOptions.Panel, onClose: (() -> Unit)?) {
  Row(
    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 20.dp, end = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = stringResource(panel.label),
      style = AppTheme.typography.headlineSmall,
      modifier = Modifier.weight(1f).semantics { heading() },
    )
    if (onClose != null) {
      val closeFocus = remember { FocusRequester() }
      // Resizing can dismiss a modal sheet and leave focus outside the expanded player.
      LaunchedEffect(panel) { closeFocus.requestFocus() }
      IconButton(
        onClick = onClose,
        modifier =
          Modifier.focusRequester(closeFocus).testTag("playback-${panel.name.lowercase()}-close"),
      ) {
        Icon(
          imageVector = Icons.Default.Close,
          contentDescription = stringResource(Res.string.close),
        )
      }
    }
  }
}
