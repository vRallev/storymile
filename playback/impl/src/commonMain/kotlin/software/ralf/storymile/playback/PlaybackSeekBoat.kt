package software.ralf.storymile.playback

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import org.jetbrains.compose.resources.painterResource
import software.ralf.storymile.playback.impl.generated.resources.Res
import software.ralf.storymile.playback.impl.generated.resources.seek_boat

/** Grow the boat during a drag and settle it on release, even while a seek is pending. */
@Composable
internal fun PlaybackSeekBoat(interaction: InteractionSource, modifier: Modifier) {
  val dragging by interaction.collectIsDraggedAsState()
  val scale by
    animateFloatAsState(
      targetValue = if (dragging) 1.1f else 1f,
      animationSpec = tween(durationMillis = if (dragging) 140 else 220),
      label = "Seek boat scale",
    )
  Image(
    painter = painterResource(Res.drawable.seek_boat),
    contentDescription = null,
    // Keep the slider's seek range fixed by scaling only the drawing.
    modifier =
      modifier.graphicsLayer {
        scaleX = scale
        scaleY = scale
      },
  )
}
