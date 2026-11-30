package software.ralf.storymile.playback

import androidx.compose.ui.unit.dp
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import kotlin.test.Test

class PlaybackQueuePaneWidthTest {
  @Test
  fun `a separating hinge sets the pane edges including a zero-width fold`() {
    val width = 900.dp
    assertThat(
        PlaybackQueuePaneWidth.calculate(
          width = width,
          fontScale = 1f,
          hingeFromStart = 380.dp..404.dp,
        ),
      )
      .isEqualTo(PlaybackQueuePaneWidth(queueWidth = 496.dp, hingeWidth = 24.dp))
    assertThat(
        PlaybackQueuePaneWidth.calculate(
          width = width,
          fontScale = 1f,
          hingeFromStart = 550.dp..550.dp,
        ),
      )
      .isEqualTo(PlaybackQueuePaneWidth(queueWidth = 350.dp, hingeWidth = 0.dp))
    assertThat(
        PlaybackQueuePaneWidth.calculate(
          width = width,
          fontScale = 1f,
          hingeFromStart = 580.dp..625.dp,
        ),
      )
      .isNull()
  }

  @Test
  fun `larger text moves the queue into a sheet when the player needs the width`() {
    assertThat(
        PlaybackQueuePaneWidth.calculate(width = 720.dp, fontScale = 1.5f, hingeFromStart = null),
      )
      .isNull()
    val pane =
      PlaybackQueuePaneWidth.calculate(width = 720.dp, fontScale = 1f, hingeFromStart = null)
    assertThat(pane?.queueWidth).isEqualTo(720.dp * 0.44f)
    assertThat(
        PlaybackQueuePaneWidth.calculate(width = 1600.dp, fontScale = 1f, hingeFromStart = null)
          ?.queueWidth,
      )
      .isEqualTo(480.dp)
  }
}
