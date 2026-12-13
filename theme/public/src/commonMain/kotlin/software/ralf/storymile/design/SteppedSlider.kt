package software.ralf.storymile.design

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import software.ralf.storymile.theme.AppTheme

/**
 * Edits a choice with a discrete slider and step buttons. Each index from zero to [lastIndex] gets
 * one tick. Supply at least two choices.
 *
 * [tickValue] can map indices to evenly spaced numeric values for slider progress. Use indices for
 * irregular choices and [valueDescription] to announce the selected value.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SteppedSlider(
  selectedIndex: Int,
  lastIndex: Int,
  onSelect: (Int) -> Unit,
  description: String,
  valueDescription: String,
  decreaseDescription: String,
  increaseDescription: String,
  minimumLabel: String,
  maximumLabel: String,
  modifier: Modifier = Modifier,
  tickValue: (Int) -> Float = { it.toFloat() },
) {
  val interaction = remember { MutableInteractionSource() }
  val steps = lastIndex - 1
  val trackRange = tickValue(0)..tickValue(lastIndex)
  val value = tickValue(selectedIndex)
  val sliderState =
    remember(steps, trackRange) {
      SliderState(value = value, steps = steps, trackRange = trackRange).apply {
        // Allow animation frames between ticks. Material still snaps gestures to steps.
        shouldAutoSnap = false
      }
    }
  var buttonTarget by remember(sliderState) { mutableStateOf<Int?>(null) }

  fun stepTo(index: Int) {
    buttonTarget = index
    onSelect(index)
  }

  // Set the thumb before layout on a drag or an external update. Only step buttons animate.
  val animateStep = remember(sliderState, value) { buttonTarget == selectedIndex }
  if (!animateStep) {
    sliderState.value = value
  }

  LaunchedEffect(sliderState, value) {
    buttonTarget = null
    if (animateStep) {
      // A second press continues from the current thumb position.
      animate(
        initialValue = sliderState.value,
        targetValue = value,
        animationSpec = tween(durationMillis = 180),
      ) { position, _ ->
        sliderState.value = position
      }
    }
  }

  Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    OutlinedIconButton(
      onClick = { stepTo(selectedIndex - 1) },
      enabled = selectedIndex > 0,
    ) {
      Icon(
        imageVector = Icons.Filled.Remove,
        contentDescription = decreaseDescription,
      )
    }
    Column(modifier = Modifier.weight(1f)) {
      Slider(
        state = sliderState,
        onValueChange = { progress ->
          buttonTarget = null
          val index = (0..lastIndex).minBy { abs(tickValue(it) - progress) }
          // A tap on the thumb can resolve to the current tick.
          if (index != selectedIndex) {
            onSelect(index)
          }
        },
        modifier =
          Modifier.fillMaxWidth().semantics {
            contentDescription = description
            stateDescription = valueDescription
            // Announce the selected tick throughout the animation.
            progressBarRangeInfo =
              ProgressBarRangeInfo(current = value, range = trackRange, steps = steps)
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
          text = minimumLabel,
          style = AppTheme.typography.labelSmall,
          color = AppTheme.colorScheme.onSurfaceVariant,
        )
        Text(
          text = maximumLabel,
          style = AppTheme.typography.labelSmall,
          color = AppTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    OutlinedIconButton(
      onClick = { stepTo(selectedIndex + 1) },
      enabled = selectedIndex < lastIndex,
    ) {
      Icon(
        imageVector = Icons.Filled.Add,
        contentDescription = increaseDescription,
      )
    }
  }
}
