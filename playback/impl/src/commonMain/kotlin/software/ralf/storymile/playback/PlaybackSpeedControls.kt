package software.ralf.storymile.playback

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import software.ralf.storymile.design.PlaybackSpeedEditor
import software.ralf.storymile.playback.PlaybackPresenterImpl.PlayerModel
import software.ralf.storymile.playback.impl.generated.resources.Res
import software.ralf.storymile.playback.impl.generated.resources.all_episodes_of
import software.ralf.storymile.playback.impl.generated.resources.playback_speed
import software.ralf.storymile.playback.impl.generated.resources.speed
import software.ralf.storymile.playback.impl.generated.resources.use_default_speed
import software.ralf.storymile.player.PlaybackSpeed
import software.ralf.storymile.screen.LocalScreenSize
import software.ralf.storymile.screen.ScreenSize
import software.ralf.storymile.templates.LocalPlaybackTransition
import software.ralf.storymile.theme.AppTheme

internal object PlaybackSpeedControls {
  @Composable
  fun Button(
    player: PlayerModel,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    expanded: Boolean = true,
    showLabel: Boolean = true,
  ) {
    val size = LocalScreenSize.current
    val inputEnabled = PlaybackControls.inputEnabled(expanded)
    TextButton(
      onClick = {
        if (inputEnabled) {
          onClick()
        }
      },
      modifier =
        modifier.testTag(if (expanded) "playback-speed" else "playback-bar-speed").semantics {
          if (!inputEnabled) {
            hideFromAccessibility()
          }
        },
      contentPadding =
        if (expanded) PaddingValues(horizontal = 0.dp, vertical = 8.dp)
        else ButtonDefaults.TextButtonContentPadding,
    ) {
      Column(
        modifier = Modifier.width(IntrinsicSize.Max),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (expanded) 6.dp else 0.dp),
      ) {
        Label(
          text = PlaybackSpeed.format(player.speed),
          key = "speed-value",
          expanded = expanded,
          shared = size.category != ScreenSize.Category.PHONE,
          style =
            if (expanded) AppTheme.typography.headlineSmall else AppTheme.typography.titleMedium,
          color = AppTheme.colorScheme.primary,
        )
        if (showLabel) {
          Label(
            text = stringResource(Res.string.speed),
            key = "speed-label",
            expanded = expanded,
            shared = size.category != ScreenSize.Category.PHONE && size.width >= 1000.dp,
            style = if (expanded) AppTheme.typography.bodyMedium else AppTheme.typography.bodySmall,
            color =
              if (expanded) AppTheme.colorScheme.onSurfaceVariant else AppTheme.colorScheme.primary,
          )
        }
      }
    }
  }

  /** Keeps the editor open while the listener adjusts the speed of the current show. */
  @Composable
  fun Sheet(player: PlayerModel, onDismiss: () -> Unit) {
    val openedFeed = remember { player.currentEpisode.feedUrl }
    if (player.currentEpisode.feedUrl != openedFeed) {
      // The editor belongs to the show the listener opened it for.
      LaunchedEffect(Unit) { onDismiss() }
      return
    }
    ModalBottomSheet(
      onDismissRequest = onDismiss,
      sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
      modifier = Modifier.testTag("playback-speed-sheet"),
      containerColor = AppTheme.colorScheme.surfaceContainerLow,
    ) {
      Column(
        modifier =
          Modifier.fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Text(
            text = stringResource(Res.string.playback_speed),
            style = AppTheme.typography.headlineSmall,
            modifier = Modifier.weight(1f).semantics { heading() },
          )
          Text(
            text = PlaybackSpeed.format(player.speed),
            color = AppTheme.colorScheme.primary,
            style = AppTheme.typography.headlineSmall,
          )
        }
        Text(
          text = stringResource(Res.string.all_episodes_of, player.showTitle),
          color = AppTheme.colorScheme.onSurfaceVariant,
          style = AppTheme.typography.bodyMedium,
        )
        PlaybackSpeedEditor(
          speed = player.speed,
          rates = PlaybackSpeed.rates,
          formatSpeed = { PlaybackSpeed.format(it) },
          onSpeedChange = player.onSpeed,
        )
        Row(
          modifier =
            Modifier.fillMaxWidth()
              .heightIn(min = 48.dp)
              .toggleable(
                value = player.useDefaultSpeed,
                role = Role.Switch,
                onValueChange = player.onUseDefaultSpeedChange,
              ),
          horizontalArrangement = Arrangement.spacedBy(16.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = stringResource(Res.string.use_default_speed),
            style = AppTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
          )
          Switch(checked = player.useDefaultSpeed, onCheckedChange = null)
        }
      }
    }
  }

  @Composable
  private fun Label(
    text: String,
    key: String,
    expanded: Boolean,
    shared: Boolean,
    style: TextStyle,
    color: Color,
  ) {
    val transition = LocalPlaybackTransition.current
    val textStyle = style.copy(color = color, textAlign = TextAlign.Center)
    val label: @Composable () -> Unit = {
      Text(
        text,
        style = textStyle,
        modifier = Modifier.testTag("playback-$key-${if (expanded) "expanded" else "collapsed"}"),
      )
    }
    if (transition == null || !shared) {
      label()
    } else {
      transition.SharedText(
        key = key,
        expanded = expanded,
        text = text,
        style = textStyle,
        modifier = Modifier.fillMaxWidth(),
        verticalArc = 80.dp,
      ) {
        label()
      }
    }
  }
}
