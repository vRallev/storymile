package software.ralf.storymile.episodedetails

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircleOutline
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import assertk.assertThat
import assertk.assertions.isLessThan
import assertk.assertions.isTrue
import kotlin.math.abs
import kotlin.test.Test
import software.ralf.storymile.downloads.DownloadRepository.Status

class EpisodeActionIconTest {
  @Test
  fun `queue icon morphs between Material endpoints and reverses in flight`() {
    listOf(LayoutDirection.Ltr, LayoutDirection.Rtl).forEach { direction ->
      runDesktopComposeUiTest(width = 160, height = 96) {
        val queued = mutableStateOf(false)
        setContent {
          CompositionLocalProvider(
            LocalContentColor provides Color.Black,
            LocalLayoutDirection provides direction,
          ) {
            Row(Modifier.background(Color.White)) {
              QueueIcon(isQueued = queued.value, modifier = Modifier.testTag("icon"))
              Icon(
                imageVector = Icons.AutoMirrored.Filled.PlaylistAdd,
                contentDescription = null,
                modifier = Modifier.testTag("playlist-add"),
              )
              Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = null,
                modifier = Modifier.testTag("check"),
              )
            }
          }
        }

        val playlistAdd = image("playlist-add")
        val check = image("check")
        assertThat(difference(actual = image(), expected = playlistAdd)).isLessThan(0.01f)
        mainClock.autoAdvance = false
        try {
          runOnUiThread { queued.value = true }
          mainClock.advanceTimeByFrame()
          mainClock.advanceTimeBy(128)
          val intermediate = image()
          assertThat(hasMovingInk(intermediate = intermediate, start = playlistAdd, end = check))
            .isTrue()

          runOnUiThread { queued.value = false }
          mainClock.advanceTimeByFrame()
          assertThat(difference(actual = image(), expected = intermediate)).isLessThan(0.04f)
          mainClock.advanceTimeBy(500)
          assertThat(difference(actual = image(), expected = playlistAdd)).isLessThan(0.01f)

          runOnUiThread { queued.value = true }
          mainClock.advanceTimeByFrame()
          mainClock.advanceTimeBy(500)
          assertThat(difference(actual = image(), expected = check)).isLessThan(0.01f)
        } finally {
          mainClock.autoAdvance = true
        }
      }
    }
  }

  @Test
  fun `download morph reverses on cancel and keeps moving through progress updates`() =
    runDesktopComposeUiTest(width = 240, height = 96) {
      val status = mutableStateOf<Status?>(null)
      setContent {
        CompositionLocalProvider(LocalContentColor provides Color.Black) {
          Row(Modifier.background(Color.White)) {
            val size = Modifier.size(48.dp)
            DownloadIcon(status = status.value, modifier = size.testTag("icon"))
            Icon(Icons.Outlined.FileDownload, null, size.testTag("arrow"))
            Icon(Icons.Outlined.Cancel, null, size.testTag("cancel"))
            Icon(Icons.Filled.CheckCircleOutline, null, size.testTag("check"))
          }
        }
      }
      val arrow = image("arrow")
      val cancel = image("cancel")
      val check = image("check")
      assertThat(difference(actual = image(), expected = arrow)).isLessThan(0.01f)
      mainClock.autoAdvance = false
      try {
        runOnUiThread { status.value = Status.Pending }
        mainClock.advanceTimeBy(160)
        val opening = image()
        assertThat(hasMovingInk(intermediate = opening, start = arrow, end = cancel)).isTrue()

        runOnUiThread { status.value = null }
        mainClock.advanceTimeByFrame()
        assertThat(difference(actual = image(), expected = opening)).isLessThan(0.04f)
        mainClock.advanceTimeBy(400)
        assertThat(difference(actual = image(), expected = arrow)).isLessThan(0.01f)

        runOnUiThread { status.value = Status.Pending }
        repeat(5) {
          mainClock.advanceTimeBy(80)
          runOnUiThread { status.value = Status.Downloading(bytes = it * 16L, total = 100) }
        }
        assertThat(difference(actual = image(), expected = cancel)).isLessThan(0.01f)

        runOnUiThread { status.value = Status.Complete(byteCount = 100) }
        mainClock.advanceTimeBy(160)
        assertThat(hasMovingInk(intermediate = image(), start = cancel, end = check)).isTrue()
        mainClock.advanceTimeBy(240)
        assertThat(difference(actual = image(), expected = check)).isLessThan(0.01f)
      } finally {
        mainClock.autoAdvance = true
      }
    }

  private fun ComposeUiTest.image(tag: String = "icon") =
    onNodeWithTag(tag, useUnmergedTree = true).captureToImage()

  private fun hasMovingInk(
    intermediate: ImageBitmap,
    start: ImageBitmap,
    end: ImageBitmap,
  ): Boolean {
    val intermediatePixels = intermediate.toPixelMap()
    val startPixels = start.toPixelMap()
    val endPixels = end.toPixelMap()
    for (y in 0 until intermediate.height) {
      for (x in 0 until intermediate.width) {
        // A crossfade cannot paint outside both endpoint silhouettes.
        if (
          intermediatePixels[x, y].red < 0.2f &&
            startPixels[x, y].red > 0.8f &&
            endPixels[x, y].red > 0.8f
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
