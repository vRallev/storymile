package software.ralf.storymile.playback

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseInOutSine
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private const val ORBIT_DURATION_MILLIS = 1_120
private val iconMorph = tween<Float>(durationMillis = 250, easing = FastOutSlowInEasing)

@Composable
internal fun PlayPauseIcon(
  isPlaying: Boolean,
  contentDescription: String,
  modifier: Modifier = Modifier,
  isBuffering: Boolean = false,
) {
  val playPauseProgress =
    animateFloatAsState(
      targetValue = if (isPlaying) 1f else 0f,
      animationSpec = iconMorph,
      label = "Play/pause icon morph",
    )
  val bufferingProgress = remember { Animatable(if (isBuffering) 1f else 0f) }
  val orbitProgress = remember { Animatable(0f) }

  LaunchedEffect(isBuffering) {
    if (isBuffering) {
      if (bufferingProgress.value < 1f) {
        bufferingProgress.animateTo(targetValue = 1f, animationSpec = iconMorph)
      }
      val remaining = 1f - orbitProgress.value
      if (remaining in 0f..<1f) {
        // Resume from the current position if buffering restarts while the orbit settles.
        orbitProgress.animateTo(
          targetValue = 1f,
          animationSpec =
            tween(
              durationMillis = (ORBIT_DURATION_MILLIS * remaining).roundToInt(),
              easing = EaseInOutSine,
            ),
        )
        orbitProgress.snapTo(0f)
      }
      orbitProgress.animateTo(
        targetValue = 1f,
        animationSpec =
          infiniteRepeatable(
            animation = tween(durationMillis = ORBIT_DURATION_MILLIS, easing = EaseInOutSine),
          ),
      )
    } else {
      if (orbitProgress.value > 0f) {
        // Align the squares before stretching the paths so they remain side by side.
        val horizontal = orbitProgress.value.roundToInt().toFloat()
        if (orbitProgress.value != horizontal) {
          orbitProgress.animateTo(
            targetValue = horizontal,
            animationSpec = tween(durationMillis = 160, easing = EaseInOutSine),
          )
        }
        orbitProgress.snapTo(0f)
      }
      if (bufferingProgress.value > 0f) {
        bufferingProgress.animateTo(targetValue = 0f, animationSpec = iconMorph)
      }
    }
  }

  Icon(
    painter =
      remember {
        PlayPauseIconPainter(
          playPauseProgress = playPauseProgress,
          bufferingProgress = bufferingProgress.asState(),
          orbitProgress = orbitProgress.asState(),
        )
      },
    contentDescription = contentDescription,
    modifier = modifier,
  )
}

private class PlayPauseIconPainter(
  private val playPauseProgress: State<Float>,
  private val bufferingProgress: State<Float>,
  private val orbitProgress: State<Float>,
) : Painter() {
  override val intrinsicSize = Size.Unspecified
  private val path = Path()
  private val iconCenter = Offset(x = 12f, y = 12f)
  private val square =
    listOf(
      Offset(x = -2f, y = -2f),
      Offset(x = 2f, y = -2f),
      Offset(x = 2f, y = 2f),
      Offset(x = -2f, y = 2f),
    )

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
    val playPause = playPauseProgress.value
    val buffering = bufferingProgress.value
    // After a half turn the identical squares have swapped places.
    val angle = PI * orbitProgress.value
    val orbitOffset = Offset(x = 4.5f * cos(angle).toFloat(), y = 4.5f * sin(angle).toFloat())
    path.reset()
    for (first in play.indices step 4) {
      val squareCenter = if (first == 0) iconCenter - orbitOffset else iconCenter + orbitOffset
      for (corner in square.indices) {
        val index = first + corner
        val resting = lerp(start = play[index], stop = pause[index], fraction = playPause)
        val point =
          lerp(start = resting, stop = squareCenter + square[corner], fraction = buffering)
        if (corner == 0) {
          path.moveTo(x = point.x, y = point.y)
        } else {
          path.lineTo(x = point.x, y = point.y)
        }
      }
      path.close()
    }
    scale(scaleX = size.width / 24f, scaleY = size.height / 24f, pivot = Offset.Zero) {
      drawPath(path = path, color = Color.Black)
    }
  }
}
