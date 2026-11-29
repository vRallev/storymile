package software.ralf.storymile.playback

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import assertk.assertThat
import assertk.assertions.isLessThan
import assertk.assertions.isTrue
import kotlin.math.abs
import kotlin.test.Test
import software.ralf.storymile.playback.PlaybackIconPainter.Glyph

class PlayPauseIconTest {
  @Test
  fun `icon morphs between the Material glyphs and reverses in flight`() =
    runDesktopComposeUiTest(width = 240, height = 96) {
      val playing = mutableStateOf(false)
      val glyphSize = 72.dp
      setContent {
        CompositionLocalProvider(LocalContentColor provides Color.Black) {
          Row(Modifier.background(Color.White)) {
            PlayPauseIcon(
              glyph = if (playing.value) Glyph.Pause else Glyph.Play,
              contentDescription = if (playing.value) "Pause" else "Play",
              modifier = Modifier.size(glyphSize).testTag("play-pause"),
            )
            Icon(
              imageVector = Icons.Filled.PlayArrow,
              contentDescription = null,
              modifier = Modifier.size(glyphSize).testTag("play"),
            )
            Icon(
              imageVector = Icons.Filled.Pause,
              contentDescription = null,
              modifier = Modifier.size(glyphSize).testTag("pause"),
            )
          }
        }
      }

      val play = image("play")
      val pause = image("pause")
      assertThat(difference(actual = image(), expected = play)).isLessThan(0.01f)

      mainClock.autoAdvance = false
      try {
        runOnUiThread { playing.value = true }
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeBy(96)
        onNodeWithTag("play-pause").assertContentDescriptionEquals("Pause")
        val intermediate = image()
        assertThat(hasMovingInk(intermediate = intermediate, play = play, pause = pause)).isTrue()

        runOnUiThread { playing.value = false }
        mainClock.advanceTimeByFrame()
        assertThat(difference(actual = image(), expected = intermediate)).isLessThan(0.04f)
        mainClock.advanceTimeBy(300)
        onNodeWithTag("play-pause").assertContentDescriptionEquals("Play")
        assertThat(difference(actual = image(), expected = play)).isLessThan(0.01f)

        runOnUiThread { playing.value = true }
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeBy(300)
        assertThat(difference(actual = image(), expected = pause)).isLessThan(0.01f)
      } finally {
        mainClock.autoAdvance = true
      }
    }

  private fun ComposeUiTest.image(tag: String = "play-pause"): ImageBitmap =
    onNodeWithTag(tag).captureToImage()

  private fun hasMovingInk(
    intermediate: ImageBitmap,
    play: ImageBitmap,
    pause: ImageBitmap,
  ): Boolean {
    val intermediatePixels = intermediate.toPixelMap()
    val playPixels = play.toPixelMap()
    val pausePixels = pause.toPixelMap()
    for (y in 0 until intermediate.height) {
      for (x in 0 until intermediate.width) {
        // A crossfade cannot paint outside both endpoint silhouettes.
        if (
          intermediatePixels[x, y].red < 0.2f &&
            playPixels[x, y].red > 0.8f &&
            pausePixels[x, y].red > 0.8f
        ) {
          return true
        }
      }
    }
    return false
  }

  private fun difference(actual: ImageBitmap, expected: ImageBitmap): Float {
    val actualPixels = actual.toPixelMap()
    val expectedPixels = expected.toPixelMap()
    var difference = 0f
    for (y in 0 until actualPixels.height) {
      for (x in 0 until actualPixels.width) {
        difference += abs(actualPixels[x, y].red - expectedPixels[x, y].red)
      }
    }
    return difference / (actualPixels.width * actualPixels.height)
  }
}
