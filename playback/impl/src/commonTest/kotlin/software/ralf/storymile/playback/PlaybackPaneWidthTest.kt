package software.ralf.storymile.playback

import androidx.compose.ui.unit.dp
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import kotlin.test.Test

class PlaybackPaneWidthTest {
  @Test
  fun `a separating hinge sets the pane edges including a zero-width fold`() {
    val width = 900.dp
    assertThat(
        PlaybackPaneWidth.calculate(
          width = width,
          fontScale = 1f,
          hingeFromStart = 380.dp..404.dp,
        ),
      )
      .isEqualTo(PlaybackPaneWidth(listWidth = 496.dp, hingeWidth = 24.dp))
    assertThat(
        PlaybackPaneWidth.calculate(
          width = width,
          fontScale = 1f,
          hingeFromStart = 550.dp..550.dp,
        ),
      )
      .isEqualTo(PlaybackPaneWidth(listWidth = 350.dp, hingeWidth = 0.dp))
    assertThat(
        PlaybackPaneWidth.calculate(
          width = width,
          fontScale = 1f,
          hingeFromStart = 580.dp..625.dp,
        ),
      )
      .isNull()
  }

  @Test
  fun `larger text moves the list into a sheet when the player needs the width`() {
    assertThat(
        PlaybackPaneWidth.calculate(width = 720.dp, fontScale = 1.5f, hingeFromStart = null),
      )
      .isNull()
    val pane = PlaybackPaneWidth.calculate(width = 720.dp, fontScale = 1f, hingeFromStart = null)
    assertThat(pane?.listWidth).isEqualTo(720.dp * 0.44f)
    assertThat(
        PlaybackPaneWidth.calculate(width = 1600.dp, fontScale = 1f, hingeFromStart = null)
          ?.listWidth,
      )
      .isEqualTo(480.dp)
  }
}
