package software.ralf.storymile.templates

import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Matches artwork, text and controls across the collapsed and expanded playback slots. */
@Stable
interface PlaybackTransition {
  /** Sheet expansion from collapsed (0) to expanded (1). Read during drawing or placement. */
  val fraction: Float

  /**
   * Fade after [startFraction] of travel toward this slot. Use a value in `[0, 1)`. Hidden content
   * keeps its measured size.
   */
  @Composable fun Modifier.fade(expanded: Boolean, startFraction: Float = 0f): Modifier

  /**
   * Match [key] across slots and interpolate bounds and [cornerSize]. Keep both endpoints measured.
   * Higher [zIndexInOverlay] values draw above other moving elements. [horizontalEasing] changes
   * only the horizontal motion of the leading edge. [horizontalArc] and [verticalArc] offset the
   * path right and down. [arcEasing] sets the timing.
   */
  @Composable
  fun SharedElement(
    key: Any,
    expanded: Boolean,
    cornerSize: CornerSize,
    modifier: Modifier = Modifier,
    zIndexInOverlay: Float = 0f,
    horizontalEasing: Easing = LinearEasing,
    horizontalArc: Dp = 0.dp,
    verticalArc: Dp = 0.dp,
    arcEasing: Easing = LinearEasing,
    content: @Composable BoxScope.() -> Unit,
  )

  /**
   * Draw one copy of [text] during motion. Match [text] and [style] to [content], including color
   * and a positive font size. Keep both endpoints measured for wrapping and ellipsis.
   * [horizontalArc] and [verticalArc] offset the path right and down. [arcEasing] sets the timing.
   */
  @Composable
  fun SharedText(
    key: Any,
    expanded: Boolean,
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    verticalArc: Dp = 0.dp,
    horizontalArc: Dp = 0.dp,
    arcEasing: Easing = LinearEasing,
    content: @Composable BoxScope.() -> Unit,
  )
}

/** Sheet animation shared by the collapsed and expanded playback renderers. */
val LocalPlaybackTransition = staticCompositionLocalOf<PlaybackTransition?> { null }
