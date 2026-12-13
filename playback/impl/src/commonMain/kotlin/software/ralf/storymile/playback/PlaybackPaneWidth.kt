package software.ralf.storymile.playback

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** Width of the trailing queue or chapters pane and the physical gap between it and the player. */
internal data class PlaybackPaneWidth(val listWidth: Dp, val hingeWidth: Dp) {
  companion object {
    /** Returns null when either pane would be too narrow for the user's text size. */
    fun calculate(
      width: Dp,
      fontScale: Float,
      hingeFromStart: ClosedRange<Dp>?,
      panel: PlaybackOptions.Panel = PlaybackOptions.Panel.QUEUE,
    ): PlaybackPaneWidth? {
      val scale = fontScale.coerceAtLeast(1f)
      val minPlayer = 360.dp * scale
      val minList = 300.dp * scale
      if (hingeFromStart != null) {
        val player = hingeFromStart.start
        val listWidth = width - hingeFromStart.endInclusive
        if (player < minPlayer || listWidth < minList) {
          return null
        }
        return PlaybackPaneWidth(
          listWidth = listWidth,
          hingeWidth = hingeFromStart.endInclusive - player,
        )
      }
      if (width < 680.dp * scale) {
        return null
      }
      // Tablets give the list up to 44% of the row. Wide windows use about one third.
      // Chapter titles get more space beside the compact transport controls.
      val tabletWidth = if (panel == PlaybackOptions.Panel.CHAPTERS) 416.dp else 352.dp
      val listWidth = maxOf((width * 0.44f).coerceAtMost(tabletWidth), width * 0.32f)
      return PlaybackPaneWidth(
        listWidth = listWidth.coerceIn(minList, minOf(480.dp * scale, width - minPlayer)),
        hingeWidth = 0.dp,
      )
    }
  }
}

/** Measures hinge bounds from the start of the playback host's safe drawing area. */
@Composable
internal fun playbackPaneWidth(width: Dp, panel: PlaybackOptions.Panel): PlaybackPaneWidth? {
  val density = LocalDensity.current
  val direction = LocalLayoutDirection.current
  val hinge =
    currentWindowAdaptiveInfoV2().windowPosture.hingeList.firstOrNull {
      it.isVertical && it.isSeparating
    }
  val hingeFromStart = hinge?.let {
    // Material reports physical window pixels. The playback host already applied safeDrawing.
    val leftInset = WindowInsets.safeDrawing.getLeft(density, direction)
    with(density) {
      val left = (it.bounds.left - leftInset).toDp()
      val right = (it.bounds.right - leftInset).toDp()
      if (direction == LayoutDirection.Ltr) left..right else (width - right)..(width - left)
    }
  }
  return PlaybackPaneWidth.calculate(
    width = width,
    fontScale = density.fontScale,
    hingeFromStart = hingeFromStart,
    panel = panel,
  )
}
