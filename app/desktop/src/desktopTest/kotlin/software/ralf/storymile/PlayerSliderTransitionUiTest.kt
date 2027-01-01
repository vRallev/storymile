package software.ralf.storymile

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import assertk.assertThat
import assertk.assertions.isGreaterThan
import assertk.assertions.isLessThan
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test

class PlayerSliderTransitionUiTest {
  private val uiTestRule = DesktopUiTestRule(withEpisodes = true)

  @Test
  fun `boat folds stay visible over the track throughout expansion and reversal`() {
    listOf(DpSize(1440.dp, 900.dp), DpSize(900.dp, 760.dp)).forEach { size ->
      listOf(true, false).forEach { darkTheme ->
        uiTestRule.runRobotTest(windowSize = size, darkTheme = darkTheme) {
          val collapsed = thumbBounds(expanded = false)
          val initial = onRoot().captureToImage().toPixelMap().boatFolds(collapsed)
          // A track painted over the boat at both endpoints must not pass as a stable thumb.
          assertThat(initial.getValue("sail").red - initial.getValue("keel").red)
            .isGreaterThan(0.2f)
          val collapsedTop = sheetTop()
          mainClock.autoAdvance = false
          try {
            runOnUiThread { onNodeWithTag("playback").performTouchInput { down(Offset(40f, 32f)) } }
            listOf(0.2f, 0.5f, 0.75f, 0.4f, 0.15f).forEach { target ->
              val distance = collapsedTop * (1f - target) - sheetTop()
              runOnUiThread { onRoot().performTouchInput { moveBy(Offset(0f, distance)) } }
              mainClock.advanceTimeByFrame()
              val bounds = thumbBounds(expanded = true)
              val screenshot = onRoot().captureToImage()
              if (darkTheme && size.width == 1440.dp && target == 0.2f) {
                screenshot.saveScreenshot("player-slider-dark-transition")
              }
              val moving = screenshot.toPixelMap().boatFolds(bounds)
              initial.forEach { (fold, color) ->
                assertColor(
                  actual = moving.getValue(fold),
                  expected = color,
                  description = "$fold at $target",
                )
              }
            }
          } finally {
            runOnUiThread {
              onRoot().performTouchInput {
                advanceEventTime(100)
                up()
              }
            }
            mainClock.autoAdvance = true
          }
        }
      }
    }
  }

  private fun ComposeUiTest.thumbBounds(expanded: Boolean): Rect {
    val suffix = if (expanded) "expanded" else "collapsed"
    val coordinates =
      onNodeWithTag("playback-seek-thumb-$suffix", useUnmergedTree = true)
        .fetchSemanticsNode()
        .layoutInfo
        .coordinates
    return coordinates.findRootCoordinates().localBoundingBoxOf(coordinates, clipBounds = false)
  }

  private fun ComposeUiTest.sheetTop(): Float =
    onNodeWithTag("playback-sheet").fetchSemanticsNode().boundsInRoot.top

  /** Sample inside the folds, clear of antialiased seams and on both sides of the fill. */
  private fun PixelMap.boatFolds(bounds: Rect): Map<String, Color> {
    val x = bounds.center.x.roundToInt()
    val y = bounds.center.y.roundToInt()
    return mapOf(
      "sail" to this[x - 4, y - 5],
      "keel" to this[x - 4, y + 10],
      "left hull" to this[x - 18, y],
      "right hull" to this[x + 18, y],
    )
  }

  private fun assertColor(actual: Color, expected: Color, description: String) {
    val difference =
      maxOf(
        abs(actual.red - expected.red),
        abs(actual.green - expected.green),
        abs(actual.blue - expected.blue),
      )
    assertThat(difference, "$description: expected $expected, got $actual").isLessThan(0.025f)
  }
}
