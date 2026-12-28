package software.ralf.storymile.episodedetails

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.painter.Painter
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import software.ralf.storymile.downloads.DownloadRepository.Status

/**
 * Morphs the download arrow into Cancel and then a check. The button supplies the accessible name.
 */
@Composable
internal fun DownloadIcon(status: Status?, modifier: Modifier) {
  // Retry keeps its Material glyph. Pending and all byte counts share one animation target.
  Crossfade(
    targetState = status is Status.Failed || status is Status.Retrying,
    modifier = modifier,
    animationSpec = tween(durationMillis = 120),
    label = "Download retry",
  ) { retry ->
    if (retry) {
      Icon(
        imageVector = Icons.Outlined.Refresh,
        contentDescription = null,
        modifier = Modifier.fillMaxSize(),
      )
    } else {
      // Animate the ring and check together. A fast completion can interrupt the opening tray,
      // and removing a completed download can return directly to the arrow without showing an X.
      val progress =
        animateOffsetAsState(
          targetValue =
            when (status) {
              null -> Offset.Zero
              is Status.Complete -> Offset(x = 1f, y = 1f)
              else -> Offset(x = 1f, y = 0f)
            },
          animationSpec =
            tween(
              durationMillis = if (status is Status.Complete) 300 else 340,
              easing = LinearEasing,
            ),
          label = "Download icon morph",
        )
      Icon(
        painter = remember { DownloadIconPainter(progress) },
        contentDescription = null,
        modifier = Modifier.fillMaxSize(),
      )
    }
  }
}

private class DownloadIconPainter(private val progress: State<Offset>) : Painter() {
  override val intrinsicSize = Size.Unspecified
  private val path = Path()
  private val stroke = Stroke(width = 2f)

  override fun DrawScope.onDraw() {
    val (ring, check) = progress.value
    path.reset()
    drawTray(ease(ring))
    drawMark(ring = ring, check = check)
    scale(scaleX = size.width / 24f, scaleY = size.height / 24f, pivot = Offset.Zero) {
      drawPath(path = path, color = Color.Black, style = stroke)
    }
  }

  /** Round the bottom corners as the two sides curl up and meet at the top of the ring. */
  private fun drawTray(fraction: Float) {
    val remaining = (1f - fraction) * (1f - fraction)
    val radius = 9f - 2f * remaining
    val halfBase = 6f * remaining
    val corner = radius - halfBase
    val sweep = 90f * fraction.pow(1.35f)
    val top = Rect(center = Offset(x = 12f, y = 12f + halfBase / 2f), radius = radius)
    val left = Rect(center = Offset(x = 12f - halfBase, y = 12f + halfBase), radius = corner)
    val right = Rect(center = Offset(x = 12f + halfBase, y = 12f + halfBase), radius = corner)
    path.arcTo(
      rect = top,
      startAngleDegrees = 180f + sweep,
      sweepAngleDegrees = -sweep,
      forceMoveTo = true,
    )
    path.arcTo(rect = left, startAngleDegrees = 180f, sweepAngleDegrees = -90f, forceMoveTo = false)
    path.arcTo(rect = right, startAngleDegrees = 90f, sweepAngleDegrees = -90f, forceMoveTo = false)
    path.arcTo(rect = top, startAngleDegrees = 0f, sweepAngleDegrees = -sweep, forceMoveTo = false)
    if (fraction == 1f) {
      path.close()
    }
  }

  private fun drawMark(ring: Float, check: Float) {
    // Centerlines of the Material glyphs in a 24-unit viewport, inset by half a diagonal stroke.
    val arm = 4.293f
    val lift = ease(ring / 0.93f)
    val finish = ease(check / 0.91f)
    val x = 12f - 2f * finish
    val y = 14.586f - 2.586f * lift + 3.586f * finish
    val longArm = arm + 3f * ease((check - 0.1f) / 0.9f)
    path.moveTo(x = x - arm, y = y - arm)
    path.lineTo(x = x, y = y)
    path.lineTo(x = x + longArm, y = y - longArm)

    // Slide the shaft through the arrowhead. Its two lower arms retract as the check grows.
    val shaft = 10.586f * (1f - ease(ring / 0.54f))
    path.moveTo(x = x, y = y)
    path.lineTo(x = x, y = y - shaft)
    val cancel = ring - check
    val length = arm * sqrt(2f) * ease((cancel - 0.21f) / 0.72f)
    val angle = (PI.toFloat() / 4f) * ease((ring - 0.17f) / 0.61f)
    val dx = length * sin(angle)
    val dy = length * cos(angle)
    path.moveTo(x = x - dx, y = y + dy)
    path.lineTo(x = x, y = y)
    path.lineTo(x = x + dx, y = y + dy)
  }

  // Each stroke starts and stops at rest within its part of the transition.
  private fun ease(fraction: Float): Float {
    val t = fraction.coerceIn(minimumValue = 0f, maximumValue = 1f)
    return t * t * (3f - 2f * t)
  }
}
