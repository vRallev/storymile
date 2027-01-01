package software.ralf.storymile.design

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNotEqualTo
import assertk.assertions.isStrictlyBetween
import assertk.assertions.isTrue
import kotlin.test.Test
import software.ralf.storymile.theme.StorymileColorSchemes

class EpisodeProgressBarTest {
  @Test
  fun `time and equalizer fade onto the played side as the boat passes`() =
    runDesktopComposeUiTest(width = 360, height = 32) {
      var position by mutableFloatStateOf(0.07f)
      mainClock.autoAdvance = false
      try {
        setContent {
          MaterialTheme(colorScheme = StorymileColorSchemes.harborNight) {
            EpisodeSeekTrack(
              progress = position,
              label = "50 min left",
              isPlaying = true,
              thumbWidth = 76.dp,
            )
          }
        }
        // Sample only the played fill, away from the changing edge and the boat itself.
        fun darkestInk(columns: IntRange): Float {
          val pixels = onRoot().captureToImage().toPixelMap()
          return columns.minOf { x -> (10..21).minOf { y -> pixels[x, y].luminance() } }
        }

        fun checkFade(target: Float, columns: IntRange) {
          val empty = darkestInk(columns)
          runOnUiThread { position = target }
          mainClock.advanceTimeBy(80)
          val fading = darkestInk(columns)
          mainClock.advanceTimeBy(300)
          val settled = darkestInk(columns)
          assertThat(fading).isStrictlyBetween(settled, empty)
        }

        mainClock.advanceTimeBy(48)
        checkFade(target = 0.09f, columns = 9..19)
        // The leading equalizer shifts the label's crossover just beyond the midpoint.
        runOnUiThread { position = 0.52f }
        mainClock.advanceTimeBy(300)
        checkFade(target = 0.55f, columns = 65..150)
      } finally {
        mainClock.autoAdvance = true
      }
    }

  @Test
  fun `a compact bar shows one complete label with contrasting text across the fill`() {
    runDesktopComposeUiTest(width = 112, height = 64) {
      setContent {
        CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 2f)) {
          MaterialTheme(colorScheme = StorymileColorSchemes.harborNight) {
            EpisodeProgressBar(progress = 0.5f, label = "100 min left", isPlaying = false)
          }
        }
      }
      val bar = onNodeWithText("100 min left")
      val range = bar.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
      assertThat(range.current).isEqualTo(0.5f)
      val layouts = mutableListOf<TextLayoutResult>()
      bar.performSemanticsAction(SemanticsActions.GetTextLayoutResult) {
        assertThat(it(layouts)).isTrue()
      }
      assertThat(layouts.single().isLineEllipsized(0)).isFalse()

      // Stay inside the track, away from the rounded ends and the curved fill boundary. The
      // played half must contain dark letters and the remaining half must contain light ones.
      val pixels = bar.captureToImage().toPixelMap()
      val middle = pixels.width / 2
      val rows = pixels.height / 4 until pixels.height * 3 / 4
      val left = pixels.width / 4 until middle - 6
      val right = middle + 6 until pixels.width * 3 / 4
      assertThat(rows.any { y -> left.any { x -> pixels[x, y].luminance() < 0.04f } }).isTrue()
      assertThat(rows.any { y -> right.any { x -> pixels[x, y].luminance() > 0.65f } }).isTrue()
    }
  }

  @Test
  fun `reduced motion retains a still equalizer and pausing removes it`() {
    val motion =
      object : MotionDurationScale {
        override var scaleFactor by mutableFloatStateOf(1f)
      }
    runDesktopComposeUiTest(width = 200, height = 48, effectContext = motion) {
      var playing by mutableStateOf(true)
      mainClock.autoAdvance = false
      try {
        setContent {
          EpisodeProgressBar(progress = 0.05f, label = "50 min left", isPlaying = playing)
        }
        val bar = onNodeWithText("50 min left")

        fun leadingPixels(): List<Color> {
          val pixels = bar.captureToImage().toPixelMap()
          return buildList {
            for (y in 0 until pixels.height) {
              for (x in 0 until pixels.width / 10) {
                add(pixels[x, y])
              }
            }
          }
        }

        mainClock.advanceTimeBy(48)
        val first = leadingPixels()
        mainClock.advanceTimeBy(240)
        assertThat(leadingPixels()).isNotEqualTo(first)

        runOnUiThread { motion.scaleFactor = 0f }
        mainClock.advanceTimeBy(48)
        val still = leadingPixels()
        mainClock.advanceTimeBy(240)
        assertThat(leadingPixels()).isEqualTo(still)
        runOnUiThread { playing = false }
        mainClock.advanceTimeByFrame()
        assertThat(leadingPixels()).isNotEqualTo(still)
      } finally {
        mainClock.autoAdvance = true
      }
    }
  }
}
