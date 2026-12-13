package software.ralf.storymile.design

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kotlin.math.abs
import org.jetbrains.compose.resources.stringResource
import software.ralf.storymile.theme.generated.resources.Res
import software.ralf.storymile.theme.generated.resources.decrease_playback_speed
import software.ralf.storymile.theme.generated.resources.increase_playback_speed
import software.ralf.storymile.theme.generated.resources.playback_speed

/**
 * Adjusts [speed] with a slider and step buttons. Supply at least two evenly spaced [rates] in
 * ascending order. [formatSpeed] labels the endpoints and the current value for accessibility.
 */
@Composable
fun PlaybackSpeedEditor(
  speed: Float,
  rates: List<Float>,
  formatSpeed: (Float) -> String,
  onSpeedChange: (Float) -> Unit,
  modifier: Modifier = Modifier,
) {
  val selected = rates.indices.minBy { abs(rates[it] - speed) }
  SteppedSlider(
    selectedIndex = selected,
    lastIndex = rates.lastIndex,
    onSelect = { onSpeedChange(rates[it]) },
    description = stringResource(Res.string.playback_speed),
    valueDescription = formatSpeed(rates[selected]),
    decreaseDescription = stringResource(Res.string.decrease_playback_speed),
    increaseDescription = stringResource(Res.string.increase_playback_speed),
    minimumLabel = formatSpeed(rates.first()),
    maximumLabel = formatSpeed(rates.last()),
    modifier = modifier,
    tickValue = { rates[it] },
  )
}
