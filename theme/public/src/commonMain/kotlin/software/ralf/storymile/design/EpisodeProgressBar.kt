package software.ralf.storymile.design

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import kotlin.math.PI
import kotlin.math.sin
import software.ralf.storymile.theme.AppTheme

// Only the leading end needs space for the equalizer.
private val seekLabelStartInset = 26.dp
private val seekLabelEndInset = 6.dp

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
  val typography = AppTheme.typography
  val labelStyle = if (isStatusLabel) typography.labelSmall else typography.labelMedium
  EpisodeTrack(
    fraction = fraction ?: 0f,
    label = label,
    isPlaying = isPlaying,
    style = labelStyle.copy(lineHeight = typography.labelLarge.fontSize),
    modifier =
      modifier
        .widthIn(max = 260.dp)
        .fillMaxWidth()
        .then(if (fraction == null) Modifier else Modifier.progressSemantics(fraction)),
    labelModifier = Modifier.padding(horizontal = if (isPlaying) 19.dp else 6.dp),
  )
}

/**
 * Draws a player capsule under a slider thumb. [progress] runs from 0 to 1 over the thumb's travel.
 * Include both half-thumb insets in the track width. The slider owns seek semantics.
 */
@Composable
fun EpisodeSeekTrack(
  progress: Float,
  label: String,
  isPlaying: Boolean,
  thumbWidth: Dp,
  modifier: Modifier = Modifier,
) {
  BoxWithConstraints(modifier.fillMaxWidth().height(32.dp)) {
    val travel = (maxWidth - thumbWidth).coerceAtLeast(0.dp)
    val position = travel * progress.coerceIn(0f, 1f)
    val thumb = position + thumbWidth / 2
    // At either stop, extend the fill through the rounded end behind the thumb.
    val edge =
      thumb - (thumbWidth / 2 - position).coerceAtLeast(0.dp) +
        (thumbWidth / 2 - (travel - position)).coerceAtLeast(0.dp)
    // Switch sides halfway through the usable space. Reserve the same label width on both
    // sides so the font size stays stable as the boat passes the text.
    val available = ((travel - seekLabelStartInset - seekLabelEndInset) / 2).coerceAtLeast(0.dp)
    val labelBefore by
      animateFloatAsState(
        targetValue = if (position >= seekLabelStartInset + available) 1f else 0f,
        animationSpec = tween(240),
        label = "Time left side",
      )
    val meterBefore by
      animateFloatAsState(
        targetValue = if (position >= 24.dp) 1f else 0f,
        animationSpec = tween(200),
        label = "Equalizer side",
      )
    EpisodeTrack(
      fraction = if (maxWidth > 0.dp) (edge / maxWidth).coerceIn(0f, 1f) else 0f,
      label = label.takeIf { available >= 56.dp }.orEmpty(),
      isPlaying = isPlaying && travel >= 48.dp,
      style = AppTheme.typography.labelLarge,
      modifier = Modifier.matchParentSize(),
      labelModifier = Modifier.wrapContentSize().widthIn(max = available),
      thumbCenter = thumb,
      thumbRadius = thumbWidth / 2,
      labelBefore = { labelBefore },
      // A fast seek can outrun the fade. Keep the outgoing meter near the leading end.
      meterBefore = { maxOf(meterBefore, ((position - 24.dp) / 12.dp).coerceIn(0f, 1f)) },
    )
  }
}

/** Lists and the player share a single measured label, fill shape and equalizer clock. */
@Composable
private fun EpisodeTrack(
  fraction: Float,
  label: String,
  isPlaying: Boolean,
  style: TextStyle,
  modifier: Modifier,
  labelModifier: Modifier,
  thumbCenter: Dp = Dp.Unspecified,
  thumbRadius: Dp = 0.dp,
  labelBefore: () -> Float = { 0f },
  meterBefore: () -> Float = { 1f },
) {
  val colors = AppTheme.colorScheme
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
    style = style,
    fontWeight = FontWeight.SemiBold,
    color = colors.onPrimaryContainer,
    textAlign = TextAlign.Center,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
    autoSize = episodeLabelAutoSize(style.fontSize),
    onTextLayout = { layout = it },
    modifier =
      modifier
        .clip(CircleShape)
        .drawWithCache {
          val seek = thumbCenter.isSpecified
          val thumb = if (seek) thumbCenter.toPx() else 0f
          val radius = thumbRadius.toPx()
          val played =
            playedPath(
              size = size,
              fraction = fraction,
              direction = layoutDirection,
              depth = if (seek) 10.dp.toPx() else 5.dp.toPx(),
            )
          onDrawWithContent {
            // Only the glyphs change sides. The slider thumb follows the pointer without lag.
            fun DrawScope.drawTrack(background: Color, foreground: Color) {
              drawRect(background)
              layout?.let { text ->
                drawLabel(
                  text = text,
                  color = foreground,
                  thumb = thumb,
                  radius = radius,
                  playing = isPlaying,
                  fractionBefore = labelBefore(),
                )
              }
              phase?.let {
                drawOnSides(
                  before = if (seek) 14.dp.toPx() else 11.dp.toPx(),
                  after = thumb + radius + 5.dp.toPx(),
                  fractionBefore = meterBefore(),
                ) { x, alpha ->
                  drawEqualizer(phase = it.value, color = foreground.copy(alpha = alpha), x = x)
                }
              }
            }
            // Repaint the same glyphs across the curved boundary without a second text node.
            drawTrack(background = colors.primaryContainer, foreground = colors.onPrimaryContainer)
            clipPath(played) {
              drawTrack(background = colors.primary, foreground = colors.onPrimary)
            }
          }
        }
        .then(labelModifier),
  )
}

/** Keep list labels centered. Only move player labels when the boat or meter needs space. */
private fun DrawScope.drawLabel(
  text: TextLayoutResult,
  color: Color,
  thumb: Float,
  radius: Float,
  playing: Boolean,
  fractionBefore: Float,
) {
  if (radius == 0f) {
    drawText(textLayoutResult = text, color = color, topLeft = center - text.size.toSize().center)
    return
  }
  val half = text.size.width / 2f
  val gap = radius + half
  // At the leading end, the meter can follow the boat until it has room to switch sides.
  val anchor = if (playing) maxOf(center.x, 2 * radius + 38.dp.toPx() + half) else center.x
  val before = minOf(center.x, thumb - gap)
  val after = maxOf(anchor, thumb + gap)
  // A tap across the track can leave the outgoing label entirely outside the capsule.
  val fraction =
    when {
      before - half < seekLabelStartInset.toPx() -> 0f
      after + half > size.width - seekLabelEndInset.toPx() -> 1f
      else -> fractionBefore
    }
  drawOnSides(
    before = before,
    after = after,
    fractionBefore = fraction,
  ) { x, alpha ->
    drawText(
      textLayoutResult = text,
      color = color.copy(alpha = alpha),
      topLeft = Offset(x = x, y = center.y) - text.size.toSize().center,
    )
  }
}

/** Slide and crossfade beside the thumb so it never sweeps through a word. */
private inline fun DrawScope.drawOnSides(
  before: Float,
  after: Float,
  fractionBefore: Float,
  draw: (x: Float, alpha: Float) -> Unit,
) {
  val rtl = layoutDirection == LayoutDirection.Rtl
  val slide = 5.dp.toPx()
  if (fractionBefore > 0f) {
    val x = before + (1f - fractionBefore) * slide
    draw(if (rtl) size.width - x else x, fractionBefore)
  }
  if (fractionBefore < 1f) {
    val x = after - fractionBefore * slide
    draw(if (rtl) size.width - x else x, 1f - fractionBefore)
  }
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

/** Draw three staggered bars on a common baseline centered at [x]. */
private fun DrawScope.drawEqualizer(phase: Float, color: Color, x: Float) {
  val width = 2.dp.toPx()
  repeat(3) { index ->
    val offset = (4 * index - 4).dp.toPx()
    val centerX = if (layoutDirection == LayoutDirection.Ltr) x + offset else x - offset
    val height = (7f + 3f * sin(phase + 2f * index)).dp.toPx()
    drawRoundRect(
      color = color,
      topLeft = Offset(x = centerX - width / 2, y = center.y + 5.dp.toPx() - height),
      size = Size(width = width, height = height),
      cornerRadius = CornerRadius(0.8.dp.toPx()),
    )
  }
}
