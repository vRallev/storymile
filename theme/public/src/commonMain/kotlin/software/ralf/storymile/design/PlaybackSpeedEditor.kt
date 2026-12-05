package software.ralf.storymile.design

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import org.jetbrains.compose.resources.stringResource
import software.ralf.storymile.theme.AppTheme
import software.ralf.storymile.theme.generated.resources.Res
import software.ralf.storymile.theme.generated.resources.decrease_playback_speed
import software.ralf.storymile.theme.generated.resources.increase_playback_speed
import software.ralf.storymile.theme.generated.resources.playback_speed

/**
 * Adjusts [speed] with a slider and step buttons. Supply at least two evenly spaced [rates] in
 * ascending order. [formatSpeed] labels the endpoints and the current value for accessibility.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaybackSpeedEditor(
  speed: Float,
  rates: List<Float>,
  formatSpeed: (Float) -> String,
  onSpeedChange: (Float) -> Unit,
  modifier: Modifier = Modifier,
) {
  fun nearestIndex(value: Float) = rates.indices.minBy { abs(rates[it] - value) }

  val selected = nearestIndex(speed)
  val minimum = rates.first()
  val maximum = rates.last()
  val description = stringResource(Res.string.playback_speed)
  val interaction = remember { MutableInteractionSource() }
  val steps = rates.size - 2
  val trackRange = minimum..maximum
  val sliderState =
    remember(steps, trackRange) {
      SliderState(value = rates[selected], steps = steps, trackRange = trackRange)
    }
  // Keep the thumb in sync when a step button or a new model changes the speed.
  sliderState.value = rates[selected]
  Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    OutlinedIconButton(
      onClick = { onSpeedChange(rates[selected - 1]) },
      enabled = selected > 0,
    ) {
      Icon(
        imageVector = Icons.Filled.Remove,
        contentDescription = stringResource(Res.string.decrease_playback_speed),
      )
    }
    Column(modifier = Modifier.weight(1f)) {
      Slider(
        state = sliderState,
        onValueChange = {
          val index = nearestIndex(it)
          // A rounded tick can match the current speed after a tap on the thumb.
          if (index != selected) {
            onSpeedChange(rates[index])
          }
        },
        modifier =
          Modifier.fillMaxWidth().semantics {
            contentDescription = description
            stateDescription = formatSpeed(rates[selected])
          },
        interactionSource = interaction,
        thumb = {
          SliderDefaults.Thumb(interactionSource = interaction, thumbSize = DpSize(16.dp, 16.dp))
        },
        track = { state ->
          SliderDefaults.Track(
            sliderState = state,
            modifier = Modifier.height(4.dp),
            thumbTrackGapSize = 0.dp,
          )
        },
      )
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(
          text = formatSpeed(minimum),
          style = AppTheme.typography.labelSmall,
          color = AppTheme.colorScheme.onSurfaceVariant,
        )
        Text(
          text = formatSpeed(maximum),
          style = AppTheme.typography.labelSmall,
          color = AppTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    OutlinedIconButton(
      onClick = { onSpeedChange(rates[selected + 1]) },
      enabled = selected < rates.lastIndex,
    ) {
      Icon(
        imageVector = Icons.Filled.Add,
        contentDescription = stringResource(Res.string.increase_playback_speed),
      )
    }
  }
}
