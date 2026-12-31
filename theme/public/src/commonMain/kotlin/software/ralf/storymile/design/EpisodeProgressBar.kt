package software.ralf.storymile.design

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.HorizontalAlignmentLine
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import kotlin.math.PI
import kotlin.math.sin
import software.ralf.storymile.theme.AppTheme

/** The edge to align with the cover, even when a description follows the bar. */
internal val EpisodeProgressBottom = HorizontalAlignmentLine(::maxOf)

/**
 * Shows the fraction played from 0 to 1, or an unfilled track for an unknown duration. Keep [label]
 * short, such as the time remaining. The label stays centered as [progress] changes. [isPlaying]
 * adds a leading equalizer. Set [isStatusLabel] for a status such as "Played" so letters with
 * descenders fit in the same track as the time.
 */
@Composable
fun EpisodeProgressBar(
  progress: Float?,
  label: String,
  isPlaying: Boolean,
  modifier: Modifier = Modifier,
  isStatusLabel: Boolean = false,
) {
  val fraction = progress?.coerceIn(0f, 1f)
  val colors = AppTheme.colorScheme
  val typography = AppTheme.typography
  val labelStyle = if (isStatusLabel) typography.labelSmall else typography.labelMedium
  var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
  // Compose suspends an infinite transition at its target when motion is disabled. A full cycle
  // leaves the same three distinct bar heights as the first frame.
  val phase =
    if (isPlaying) {
      rememberInfiniteTransition(label = "Episode equalizer")
        .animateFloat(
          initialValue = 0f,
          targetValue = 2f * PI.toFloat(),
          animationSpec =
            infiniteRepeatable(animation = tween(durationMillis = 960, easing = LinearEasing)),
          label = "Equalizer phase",
        )
    } else {
      null
    }

  Text(
    text = label,
    // Let the track grow with the user's text scale instead of imposing a fixed height.
    style = labelStyle.copy(lineHeight = typography.labelLarge.fontSize),
    fontWeight = FontWeight.SemiBold,
    color = colors.onPrimaryContainer,
    textAlign = TextAlign.Center,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
    autoSize = episodeLabelAutoSize(labelStyle.fontSize),
    onTextLayout = { layout = it },
    modifier =
      modifier
        .widthIn(max = 260.dp)
        .fillMaxWidth()
        .then(if (fraction == null) Modifier else Modifier.progressSemantics(fraction))
        .layout { measurable, constraints ->
          val bar = measurable.measure(constraints)
          layout(
            width = bar.width,
            height = bar.height,
            alignmentLines = mapOf(EpisodeProgressBottom to bar.height),
          ) {
            bar.place(x = 0, y = 0)
          }
        }
        .clip(CircleShape)
        .drawWithCache {
          val played =
            playedPath(
              size = size,
              fraction = fraction ?: 0f,
              direction = layoutDirection,
              depth = 5.dp.toPx(),
            )
          onDrawWithContent {
            drawRect(colors.primaryContainer)
            drawContent()
            phase?.let { drawEqualizer(phase = it.value, color = colors.onPrimaryContainer) }

            // Repaint the same glyphs in the fill's foreground color. A boundary through a
            // character must change its contrast without moving it or adding a second text node.
            clipPath(played) {
              drawRect(colors.primary)
              layout?.let {
                drawText(
                  textLayoutResult = it,
                  color = colors.onPrimary,
                  topLeft = center - it.size.toSize().center,
                )
              }
              phase?.let { drawEqualizer(phase = it.value, color = colors.onPrimary) }
            }
          }
        }
        // Reserve equal space on both ends so the icon never shifts the label off center.
        .padding(horizontal = if (isPlaying) 19.dp else 6.dp),
  )
}

/**
 * Fit a date or time on a single line. Try [fontSize] first. For narrow layouts, allow the label to
 * shrink down to the unscaled small label size before truncating.
 */
@Composable
fun episodeLabelAutoSize(fontSize: TextUnit): TextAutoSize {
  val small = AppTheme.typography.labelSmall.fontSize
  val minimum = with(LocalDensity.current) { small.value.dp.toSp() }
  return TextAutoSize.StepBased(
    minFontSize = minOf(fontSize.value, minimum.value).sp,
    maxFontSize = fontSize,
    stepSize = 1.sp,
  )
}

/** Taper the curve near either end so an empty or full bar has no stray sliver. */
private fun playedPath(
  size: Size,
  fraction: Float,
  direction: LayoutDirection,
  depth: Float,
): Path {
  val start = if (direction == LayoutDirection.Ltr) 0f else size.width
  val width = size.width * fraction
  val curve = minOf(depth, width, size.width - width)
  val sign = if (direction == LayoutDirection.Ltr) 1f else -1f
  val top = start + sign * (width + curve)
  val bottom = start + sign * (width - curve)
  return Path().apply {
    moveTo(x = start, y = 0f)
    lineTo(x = top, y = 0f)
    cubicTo(
      x1 = top,
      y1 = size.height * 0.6f,
      x2 = bottom,
      y2 = size.height * 0.4f,
      x3 = bottom,
      y3 = size.height,
    )
    lineTo(x = start, y = size.height)
    close()
  }
}

/** Draw three staggered bars on a common baseline at the leading edge. */
private fun DrawScope.drawEqualizer(phase: Float, color: Color) {
  val width = 2.dp.toPx()
  repeat(3) { index ->
    val inset = (6 + 4 * index).dp.toPx()
    val x = if (layoutDirection == LayoutDirection.Ltr) inset else size.width - inset - width
    val height = (7f + 3f * sin(phase + 2f * index)).dp.toPx()
    drawRoundRect(
      color = color,
      topLeft = Offset(x = x, y = center.y + 5.dp.toPx() - height),
      size = Size(width = width, height = height),
      cornerRadius = CornerRadius(0.8.dp.toPx()),
    )
  }
}
