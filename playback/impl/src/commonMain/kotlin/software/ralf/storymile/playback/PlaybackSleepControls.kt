package software.ralf.storymile.playback

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.LastPage
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import org.jetbrains.compose.resources.stringResource
import software.ralf.storymile.playback.PlaybackPresenterImpl.SleepTimerModel
import software.ralf.storymile.playback.impl.generated.resources.Res
import software.ralf.storymile.playback.impl.generated.resources.sleep_at_end
import software.ralf.storymile.playback.impl.generated.resources.sleep_cancel
import software.ralf.storymile.playback.impl.generated.resources.sleep_end_of_episode
import software.ralf.storymile.playback.impl.generated.resources.sleep_extend
import software.ralf.storymile.playback.impl.generated.resources.sleep_minutes
import software.ralf.storymile.playback.impl.generated.resources.sleep_off
import software.ralf.storymile.playback.impl.generated.resources.sleep_timer
import software.ralf.storymile.sleeptimer.SleepTimer
import software.ralf.storymile.theme.AppTheme

/** Shows the same countdown on the player's moon button and in the open sheet. */
internal object PlaybackSleepControls {
  @Composable
  fun label(state: SleepTimer.State): String =
    when (state) {
      SleepTimer.State.Off -> stringResource(Res.string.sleep_off)
      SleepTimer.State.EndOfEpisode -> stringResource(Res.string.sleep_at_end)
      // Keep the last partial second visible until playback pauses.
      is SleepTimer.State.Countdown ->
        PlaybackControls.time(ceil(state.remaining / 1.seconds).toInt())
    }

  /** Changes take effect immediately. Dismissing the sheet leaves the timer running. */
  @Composable
  fun Sheet(timer: SleepTimerModel, onDismiss: () -> Unit) {
    PlaybackModalBottomSheet(
      onDismissRequest = onDismiss,
      modifier = Modifier.testTag("playback-sleep-sheet"),
    ) {
      BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = maxWidth / LocalDensity.current.fontScale
        val inset = if (width < 365.dp) 16.dp else 24.dp
        Column(
          modifier =
            Modifier.fillMaxWidth()
              .verticalScroll(rememberScrollState())
              .padding(start = inset, end = inset, bottom = 20.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Header(timer.state)
          Presets(timer = timer, columns = if (width < 300.dp) 3 else 5)
          EndOfEpisode(timer)
          Actions(timer)
        }
      }
    }
  }

  @Composable
  private fun Header(state: SleepTimer.State) {
    FlowRow(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      itemVerticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        modifier = Modifier.padding(end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Icon(
          imageVector = Icons.Default.DarkMode,
          contentDescription = null,
          tint = AppTheme.colorScheme.primary,
        )
        Text(
          text = stringResource(Res.string.sleep_timer),
          style = AppTheme.typography.headlineSmall,
          modifier = Modifier.semantics { heading() },
        )
      }
      Text(
        text = label(state),
        modifier = Modifier.testTag("playback-sleep-time"),
        style = AppTheme.typography.titleMedium,
        color = AppTheme.colorScheme.primary,
      )
    }
  }

  @Composable
  private fun Presets(timer: SleepTimerModel, columns: Int) {
    // Selection follows the requested duration, even as the countdown passes another preset.
    val duration = (timer.state as? SleepTimer.State.Countdown)?.duration
    listOf(5, 15, 30, 45, 60).chunked(columns).forEach { row ->
      Row(
        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        row.forEach { minutes ->
          val active = duration == minutes.minutes
          Button(
            onClick = { timer.onStart(minutes.minutes) },
            modifier =
              Modifier.weight(1f)
                .fillMaxHeight()
                .heightIn(min = 48.dp)
                .testTag("playback-option-sleep-$minutes")
                .semantics { selected = active },
            shape = AppTheme.shapes.medium,
            contentPadding = PaddingValues(horizontal = 2.dp, vertical = 4.dp),
            colors =
              if (active) {
                ButtonDefaults.buttonColors()
              } else {
                ButtonDefaults.buttonColors(
                  containerColor = AppTheme.colorScheme.surfaceContainerHighest,
                  contentColor = AppTheme.colorScheme.onSurface,
                )
              },
          ) {
            Text(
              text = stringResource(Res.string.sleep_minutes, minutes),
              textAlign = TextAlign.Center,
            )
          }
        }
      }
    }
  }

  @Composable
  private fun EndOfEpisode(timer: SleepTimerModel) {
    val atEnd = timer.state == SleepTimer.State.EndOfEpisode
    // A filled button's hover shadow shows through the transparent row on Desktop.
    OutlinedButton(
      onClick = timer.onEndOfEpisode,
      modifier =
        Modifier.fillMaxWidth()
          .heightIn(min = 48.dp)
          .testTag("playback-option-sleep-end")
          .semantics { selected = atEnd },
      shape = AppTheme.shapes.medium,
      contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
      border = if (atEnd) null else BorderStroke(1.dp, AppTheme.colorScheme.outlineVariant),
      colors =
        ButtonDefaults.outlinedButtonColors(
          containerColor =
            if (atEnd) AppTheme.colorScheme.secondaryContainer else Color.Transparent,
          contentColor =
            if (atEnd) {
              AppTheme.colorScheme.onSecondaryContainer
            } else {
              AppTheme.colorScheme.onSurface
            },
        ),
    ) {
      Icon(imageVector = Icons.AutoMirrored.Filled.LastPage, contentDescription = null)
      Text(
        text = stringResource(Res.string.sleep_end_of_episode),
        modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
        style = AppTheme.typography.bodyLarge,
      )
      if (atEnd) {
        Icon(imageVector = Icons.Default.Check, contentDescription = null)
      }
    }
  }

  @Composable
  private fun Actions(timer: SleepTimerModel) {
    FlowRow(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      itemVerticalAlignment = Alignment.CenterVertically,
    ) {
      TextButton(
        onClick = timer.onCancel,
        enabled = timer.state != SleepTimer.State.Off,
        modifier = Modifier.testTag("playback-sleep-cancel"),
      ) {
        Text(stringResource(Res.string.sleep_cancel))
      }
      val extraMinutes = 5
      FilledTonalButton(
        onClick = { timer.onExtend(extraMinutes.minutes) },
        enabled = timer.state is SleepTimer.State.Countdown,
        modifier = Modifier.testTag("playback-sleep-extend"),
      ) {
        Text(stringResource(Res.string.sleep_extend, extraMinutes))
      }
    }
  }
}
