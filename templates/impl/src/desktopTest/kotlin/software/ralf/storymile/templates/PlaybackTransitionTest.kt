package software.ralf.storymile.templates

import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import assertk.assertThat
import assertk.assertions.isBetween
import assertk.assertions.isCloseTo
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThan
import assertk.assertions.isLessThan
import assertk.assertions.isLessThanOrEqualTo
import assertk.assertions.isNotEmpty
import kotlin.math.abs
import kotlin.test.Test

class PlaybackTransitionTest {
  @Test
  fun `delayed fade stays hidden through halfway and reverses with the sheet`() =
    runDesktopComposeUiTest(width = 80, height = 80) {
      var progress by mutableFloatStateOf(0f)
      val transition = PlaybackTransitionImpl { progress }
      var clicks = 0
      setContent {
        Box(Modifier.fillMaxSize().background(Color.White)) {
          with(transition) {
            Box(
              Modifier.fade(expanded = true, startFraction = 0.5f)
                .fillMaxSize()
                .background(Color.Black)
                .testTag("delayed")
                .clickable(
                  interactionSource = remember { MutableInteractionSource() },
                  indication = null,
                ) {
                  clicks++
                },
            )
          }
        }
      }

      var expectedClicks = 0
      listOf(
          0f to 0f,
          0.3f to 0f,
          0.5f to 0f,
          0.75f to 0.5f,
          1f to 1f,
          0.75f to 0.5f,
          0.5f to 0f,
          0.3f to 0f,
        )
        .forEach { (fraction, opacity) ->
          runOnIdle { progress = fraction }
          assertGrayscale(onRoot().captureToImage().toPixelMap()[40, 40], 1f - opacity)
          if (opacity > 0f) {
            onNodeWithTag("delayed").assertIsDisplayed()
            expectedClicks++
          } else {
            onNodeWithTag("delayed").assertIsNotDisplayed()
          }
          onRoot().performTouchInput { click(Offset(40f, 40f)) }
          runOnIdle { assertThat(clicks).isEqualTo(expectedClicks) }
        }
    }

  @Test
  fun `exclusive content fades with the sheet and hidden controls ignore touch`() =
    runDesktopComposeUiTest(width = 160, height = 80) {
      var progress by mutableFloatStateOf(0f)
      val transition = PlaybackTransitionImpl { progress }
      val clicks = mutableMapOf(false to 0, true to 0)
      setContent {
        CompositionLocalProvider(LocalDensity provides Density(1f)) {
          Row(Modifier.fillMaxSize().background(Color.White)) {
            listOf(false, true).forEach { expanded ->
              with(transition) {
                Box(
                  Modifier.fade(expanded).size(80.dp).background(Color.Black).clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                  ) {
                    clicks[expanded] = clicks.getValue(expanded) + 1
                  },
                )
              }
            }
          }
        }
      }

      var collapsedClicks = 0
      var expandedClicks = 0
      listOf(0f, 0.5f, 1f, 0f).forEach { fraction ->
        runOnIdle { progress = fraction }
        val pixels = onRoot().captureToImage().toPixelMap()
        assertGrayscale(pixels[40, 40], fraction)
        assertGrayscale(pixels[120, 40], 1f - fraction)

        onRoot().performTouchInput {
          click(Offset(40f, 40f))
          click(Offset(120f, 40f))
        }
        if (fraction < 1f) {
          collapsedClicks++
        }
        if (fraction > 0f) {
          expandedClicks++
        }
        runOnIdle {
          assertThat(clicks.getValue(false)).isEqualTo(collapsedClicks)
          assertThat(clicks.getValue(true)).isEqualTo(expandedClicks)
        }
      }
    }

  @Test
  fun `shared controls move outside faded clipped parents and leave no endpoint ghosts`() =
    runDesktopComposeUiTest(width = 240, height = 160) {
      var progress by mutableFloatStateOf(0f)
      val transition = PlaybackTransitionImpl { progress }
      val clicks = mutableMapOf(false to 0, true to 0)
      setContent {
        CompositionLocalProvider(LocalDensity provides Density(1f)) {
          SharedTransitionLayout(Modifier.fillMaxSize().background(Color.White)) {
            CompositionLocalProvider(LocalSharedTransitionScope provides this) {
              listOf(false, true).forEach { expanded ->
                val side = if (expanded) 40.dp else 20.dp
                val position = if (expanded) 160.dp else 0.dp
                with(transition) {
                  Box(
                    Modifier.offset(position, if (expanded) 100.dp else 0.dp)
                      .fade(expanded)
                      .size(side)
                      .clipToBounds(),
                  ) {
                    SharedElement("control", expanded, CornerSize(0.dp)) {
                      Box(
                        Modifier.size(side).background(Color.Black).clickable(
                          interactionSource = remember { MutableInteractionSource() },
                          indication = null,
                        ) {
                          clicks[expanded] = clicks.getValue(expanded) + 1
                        },
                      )
                    }
                  }
                }
              }
            }
          }
        }
      }

      listOf(0f, 0.25f, 0.5f, 0.75f, 0.25f, 1f, 0f).forEachIndexed { index, fraction ->
        runOnIdle { progress = fraction }
        val pixels = onRoot().captureToImage().toPixelMap()
        val left = (160 * fraction).toInt()
        val top = (100 * fraction).toInt()
        val side = (20 + 20 * fraction).toInt()
        assertThat(
            pixels[left + side / 2, top + side / 2].red,
            "Expected an opaque shared control at step $index progress $fraction, got ${pixels[left + side / 2, top + side / 2]}",
          )
          .isLessThan(0.01f)
        assertGrayscale(pixels[left + side + 2, top + side / 2], 1f)
        if (fraction == 0f) {
          assertGrayscale(pixels[180, 120], 1f)
        } else if (fraction == 1f) {
          assertGrayscale(pixels[10, 10], 1f)
          assertGrayscale(pixels[50, 40], 1f)
        }
      }
      onRoot().performTouchInput {
        click(Offset(10f, 10f))
        click(Offset(180f, 120f))
      }
      runOnIdle {
        assertThat(clicks.getValue(false)).isEqualTo(1)
        assertThat(clicks.getValue(true)).isEqualTo(0)
        progress = 1f
      }
      onRoot().performTouchInput {
        click(Offset(10f, 10f))
        click(Offset(180f, 120f))
      }
      runOnIdle {
        assertThat(clicks.getValue(false)).isEqualTo(1)
        assertThat(clicks.getValue(true)).isEqualTo(1)
      }
    }

  @Test
  fun `shared text draws one opaque interpolated style without duplicate glyphs`() =
    runDesktopComposeUiTest(width = 320, height = 200) {
      var progress by mutableFloatStateOf(0f)
      val transition = PlaybackTransitionImpl { progress }
      val start =
        TextStyle(
          color = Color.Black,
          fontFamily = FontFamily.Monospace,
          fontSize = 20.sp,
          fontWeight = FontWeight.Normal,
          letterSpacing = 0.sp,
          lineHeight = 26.sp,
        )
      val end =
        start.copy(
          fontSize = 40.sp,
          fontWeight = FontWeight.Bold,
          letterSpacing = 4.sp,
          lineHeight = 50.sp,
        )
      val middle =
        start.copy(
          fontSize = 30.sp,
          fontWeight = FontWeight(550),
          letterSpacing = 2.sp,
          lineHeight = 38.sp,
        )
      setContent {
        CompositionLocalProvider(LocalDensity provides Density(1f)) {
          SharedTransitionLayout(Modifier.fillMaxSize().background(Color.White)) {
            CompositionLocalProvider(LocalSharedTransitionScope provides this) {
              listOf(false, true).forEach { expanded ->
                val style = if (expanded) end else start
                with(transition) {
                  Box(
                    Modifier.offset(if (expanded) 160.dp else 0.dp, if (expanded) 80.dp else 0.dp)
                      .fade(expanded),
                  ) {
                    SharedText("text", expanded, "HHH", style) {
                      BasicText("HHH", style = style)
                    }
                  }
                }
              }
              BasicText("HHH", style = middle, modifier = Modifier.offset(80.dp, 120.dp))
            }
          }
        }
      }

      runOnIdle { progress = 0.5f }
      val pixels = onRoot().captureToImage().toPixelMap()
      val actual = ink(pixels, 40)
      val expected = ink(pixels, 120)
      assertThat(actual.minimum, "Shared glyphs must remain opaque during motion").isLessThan(0.05f)
      assertThat(abs(actual.width - expected.width)).isLessThanOrEqualTo(2)
      assertThat(abs(actual.height - expected.height)).isLessThanOrEqualTo(2)
      assertThat(actual.coverage / expected.coverage).isBetween(0.85f, 1.15f)

      runOnIdle { progress = 1f }
      assertGrayscale(onRoot().captureToImage().toPixelMap()[90, 45], 1f)
      runOnIdle { progress = 0f }
      assertGrayscale(onRoot().captureToImage().toPixelMap()[180, 100], 1f)
    }

  @Test
  fun `a matching time label stays visible and updates in flight`() =
    runDesktopComposeUiTest(width = 320, height = 200) {
      var progress by mutableFloatStateOf(0f)
      var label by mutableStateOf("9:59")
      val transition: PlaybackTransition = PlaybackTransitionImpl { progress }
      val style =
        TextStyle(color = Color.Black, fontFamily = FontFamily.Monospace, fontSize = 20.sp)
      setContent {
        CompositionLocalProvider(LocalDensity provides Density(1f)) {
          Box(Modifier.fillMaxSize().background(Color.White)) {
            listOf(false, true).forEach { expanded ->
              val offset = if (expanded) Modifier.offset(x = 160.dp, y = 80.dp) else Modifier
              transition.SharedText(
                key = "time",
                expanded = expanded,
                text = label,
                style = style,
                modifier = offset,
                maxLines = 1,
              ) {
                BasicText(text = label, style = style)
              }
            }
            BasicText(
              text = label,
              style = style,
              modifier = Modifier.offset(x = 80.dp, y = 120.dp),
            )
          }
        }
      }

      runOnIdle { progress = 0.5f }
      // Crossing ten minutes also changes the measured width of both endpoints.
      for (time in listOf("9:59", "10:00")) {
        runOnIdle { label = time }
        val pixels = onRoot().captureToImage().toPixelMap()
        val actual = ink(pixels, 40)
        val expected = ink(pixels, 120)
        assertThat(abs(actual.width - expected.width)).isLessThanOrEqualTo(2)
        assertThat(actual.coverage / expected.coverage).isBetween(0.9f, 1.1f)
      }
    }

  @Test
  fun `wrapped title fades only the ending during collapse and reversal`() =
    runDesktopComposeUiTest(width = 120, height = 96) {
      var progress by mutableFloatStateOf(1f)
      val transition: PlaybackTransition = PlaybackTransitionImpl { progress }
      // The single line fits only part of the second word and needs an ellipsis.
      val title = "HHHH HHHHHH"
      val style =
        TextStyle(
          color = Color.Black,
          fontFamily = FontFamily.Monospace,
          fontSize = 24.sp,
          lineHeight = 36.sp,
        )
      setContent {
        CompositionLocalProvider(LocalDensity provides Density(1f)) {
          Box(Modifier.fillMaxSize().background(Color.White)) {
            listOf(false, true).forEach { expanded ->
              val lines = if (expanded) 2 else 1
              transition.SharedText(
                key = "title",
                expanded = expanded,
                text = title,
                style = style,
                modifier = Modifier.fillMaxWidth(),
                maxLines = lines,
              ) {
                BasicText(
                  text = title,
                  style = style,
                  maxLines = lines,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
          }
        }
      }

      val steps = listOf(1f, 0.9f, 0.7f, 0.4f, 0.06f, 0f)
      (steps + steps.reversed()).forEach { fraction ->
        runOnIdle { progress = fraction }
        val pixels = onRoot().captureToImage().toPixelMap()
        fun opacity(columns: IntRange, rows: IntRange): Float = rows.maxOf { y ->
          columns.maxOf { x -> 1f - pixels[x, y].red }
        }

        // The gap after the first word must stay clear of temporary ellipses.
        val opening = opacity(columns = 0 until 55, rows = 0 until 36)
        val ending = opacity(columns = 65 until 120, rows = 0 until 36)
        val secondLine = opacity(columns = 0 until 120, rows = 36 until 80)
        assertThat(opening, "Opening at $fraction").isGreaterThan(0.95f)
        assertThat(ending, "First line ending at $fraction").apply {
          when (fraction) {
            0f -> isGreaterThan(0.95f)
            0.06f -> isBetween(0.1f, 0.9f)
            else -> isLessThan(0.05f)
          }
        }
        assertThat(secondLine, "Second line at $fraction").apply {
          when (fraction) {
            1f,
            0.9f -> isGreaterThan(0.95f)
            0.7f -> isBetween(0.1f, 0.9f)
            else -> isLessThan(0.05f)
          }
        }
      }
    }

  @Test
  fun `fully scrolled out shared endpoints fade without appearing outside the viewport`() {
    listOf(false, true).forEach { text ->
      runDesktopComposeUiTest(width = 240, height = 160) {
        var progress by mutableFloatStateOf(0f)
        var scroll by mutableFloatStateOf(0f)
        val transition = PlaybackTransitionImpl { progress }
        setContent {
          CompositionLocalProvider(LocalDensity provides Density(1f)) {
            SharedTransitionLayout(Modifier.fillMaxSize().background(Color.White)) {
              CompositionLocalProvider(LocalSharedTransitionScope provides this) {
                listOf(false, true).forEach { expanded ->
                  val side = if (expanded) 40.dp else 20.dp
                  with(transition) {
                    Box(
                      Modifier.offset(
                          if (expanded) 160.dp else 0.dp,
                          if (expanded) 100.dp else 0.dp,
                        )
                        .fade(expanded)
                        .size(side)
                        .clipToBounds(),
                    ) {
                      val modifier = Modifier.offset(y = if (expanded) -scroll.dp else 0.dp)
                      val content: @Composable BoxScope.() -> Unit = {
                        Box(Modifier.size(side).background(Color.Black))
                      }
                      if (text) {
                        SharedText(
                          "scrolled-control",
                          expanded,
                          "H",
                          TextStyle(
                            color = Color.Black,
                            background = Color.Black,
                            fontSize = side.value.sp,
                          ),
                          modifier = modifier,
                          content = content,
                        )
                      } else {
                        SharedElement(
                          "scrolled-control",
                          expanded,
                          CornerSize(0.dp),
                          modifier = modifier,
                          content = content,
                        )
                      }
                    }
                  }
                }
              }
            }
          }
        }

        runOnIdle { progress = 1f }
        assertGrayscale(onRoot().captureToImage().toPixelMap()[180, 120], 0f)
        runOnIdle { scroll = 60f }
        assertGrayscale(onRoot().captureToImage().toPixelMap()[180, 60], 1f)
        listOf(0.99f, 0.5f, 0f).forEach { fraction ->
          runOnIdle { progress = fraction }
          val pixels = onRoot().captureToImage().toPixelMap()
          val side = 20 + 20 * fraction
          val x = (160 * fraction + side / 2).toInt()
          val y = (40 * fraction + side / 2).toInt()
          if (text && fraction > 0f && fraction < 1f) {
            val minimum =
              (0 until side.toInt()).minOf { dy ->
                (0 until side.toInt()).minOf { dx ->
                  pixels[(160 * fraction).toInt() + dx, (40 * fraction).toInt() + dy].red
                }
              }
            assertThat(minimum).isCloseTo(fraction, 0.02f)
          } else {
            assertGrayscale(pixels[x, y], fraction)
          }
        }
      }
    }
  }

  private fun ink(pixels: androidx.compose.ui.graphics.PixelMap, top: Int): Ink {
    val points = mutableListOf<Pair<Int, Int>>()
    var coverage = 0f
    var minimum = 1f
    for (y in top until top + 60) {
      for (x in 70 until 160) {
        val value = pixels[x, y].red
        coverage += 1f - value
        minimum = minOf(minimum, value)
        if (value < 0.95f) {
          points += x to y
        }
      }
    }
    assertThat(points).isNotEmpty()
    return Ink(
      points.maxOf { it.first } - points.minOf { it.first },
      points.maxOf { it.second } - points.minOf { it.second },
      coverage,
      minimum,
    )
  }

  private fun assertGrayscale(color: Color, expected: Float) {
    listOf(color.red, color.green, color.blue).forEach {
      assertThat(it, "Expected gray $expected, got $color").isCloseTo(expected, 0.01f)
    }
    assertThat(color.alpha).isEqualTo(1f)
  }

  private data class Ink(val width: Int, val height: Int, val coverage: Float, val minimum: Float)
}
