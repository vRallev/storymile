package software.ralf.storymile.playback

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.painter.Painter

@Composable
internal fun PlayPauseIcon(
  isPlaying: Boolean,
  contentDescription: String,
  modifier: Modifier = Modifier,
) {
  val progress =
    animateFloatAsState(
      targetValue = if (isPlaying) 1f else 0f,
      animationSpec = tween(durationMillis = 250, easing = FastOutSlowInEasing),
      label = "Play/pause icon morph",
    )
  Icon(
    painter = remember { PlayPauseIconPainter(progress) },
    contentDescription = contentDescription,
    modifier = modifier,
  )
}

private class PlayPauseIconPainter(private val progress: State<Float>) : Painter() {
  override val intrinsicSize = Size.Unspecified
  private val path = Path()

  // Split the 11-unit-wide play triangle 4 units from its left edge.
  private val seamTop = Offset(x = 12f, y = 5f + 7f * 4f / 11f)
  private val seamBottom = Offset(x = seamTop.x, y = 24f - seamTop.y)
  private val tip = Offset(x = 19f, y = 12f)

  // Trace both halves clockwise so their shared edge disappears at the play endpoint.
  private val play =
    listOf(
      Offset(x = 8f, y = 5f),
      seamTop,
      seamBottom,
      Offset(x = 8f, y = 19f),
      seamTop,
      tip,
      tip,
      seamBottom,
    )
  private val pause =
    listOf(
      Offset(x = 6f, y = 5f),
      Offset(x = 10f, y = 5f),
      Offset(x = 10f, y = 19f),
      Offset(x = 6f, y = 19f),
      Offset(x = 14f, y = 5f),
      Offset(x = 18f, y = 5f),
      Offset(x = 18f, y = 19f),
      Offset(x = 14f, y = 19f),
    )

  override fun DrawScope.onDraw() {
    val fraction = progress.value
    path.reset()
    for (first in play.indices step 4) {
      val start = lerp(start = play[first], stop = pause[first], fraction = fraction)
      path.moveTo(x = start.x, y = start.y)
      for (index in first + 1 until first + 4) {
        val point = lerp(start = play[index], stop = pause[index], fraction = fraction)
        path.lineTo(x = point.x, y = point.y)
      }
      path.close()
    }
    scale(scaleX = size.width / 24f, scaleY = size.height / 24f, pivot = Offset.Zero) {
      drawPath(path = path, color = Color.Black)
    }
  }
}
