package software.ralf.storymile.design

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThan
import assertk.assertions.isStrictlyBetween
import kotlin.test.Test

class SteppedSliderTest {
  @Test
  fun `step buttons select immediately while the thumb moves between ticks`() {
    runDesktopComposeUiTest(width = 480, height = 96) {
      var speed by mutableFloatStateOf(1f)
      setContent {
        PlaybackSpeedEditor(
          speed = speed,
          rates = listOf(0.5f, 1f, 1.5f, 2f),
          formatSpeed = { "$it×" },
          onSpeedChange = { speed = it },
        )
      }
      val slider = onNodeWithContentDescription("Playback speed")

      fun thumbX(): Int {
        val pixels = slider.captureToImage().toPixelMap()
        // Only the thumb extends this far above the track.
        val y = pixels.height / 2 - 5
        return (0 until pixels.width).first { pixels[it, y] != pixels[0, y] }
      }

      fun progress() =
        slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current

      val start = thumbX()
      mainClock.autoAdvance = false
      try {
        onNodeWithContentDescription("Increase playback speed").performClick()
        mainClock.advanceTimeBy(96)
        assertThat(progress()).isEqualTo(1.5f)
        val increasing = thumbX()
        mainClock.advanceTimeBy(500)
        val end = thumbX()
        assertThat(increasing).isStrictlyBetween(start, end)

        onNodeWithContentDescription("Decrease playback speed").performClick()
        mainClock.advanceTimeBy(96)
        assertThat(progress()).isEqualTo(1f)
        assertThat(thumbX()).isStrictlyBetween(start, end)
        mainClock.advanceTimeBy(500)
        assertThat(thumbX()).isEqualTo(start)

        // A new external speed interrupts the button animation and stays in sync with the label.
        onNodeWithContentDescription("Increase playback speed").performClick()
        mainClock.advanceTimeBy(96)
        speed = 2f
        mainClock.advanceTimeByFrame()
        assertThat(progress()).isEqualTo(2f)
        val updated = thumbX()
        assertThat(updated).isGreaterThan(end)
        mainClock.advanceTimeBy(500)
        assertThat(thumbX()).isEqualTo(updated)
      } finally {
        mainClock.autoAdvance = true
      }
    }
  }
}
