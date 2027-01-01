package software.ralf.storymile.playback

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.test.waitUntilDoesNotExist
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isGreaterThan
import assertk.assertions.isGreaterThanOrEqualTo
import assertk.assertions.isLessThan
import assertk.assertions.isLessThanOrEqualTo
import assertk.assertions.isNotEqualTo
import assertk.assertions.isStrictlyBetween
import assertk.assertions.isTrue
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import software.ralf.app.platform.renderer.renderCompose
import software.ralf.storymile.downloads.DownloadFailure
import software.ralf.storymile.downloads.DownloadGate.Access
import software.ralf.storymile.downloads.DownloadRepository.Status
import software.ralf.storymile.downloads.testing.FakeDownloadGate
import software.ralf.storymile.downloads.testing.FakeDownloadRepository
import software.ralf.storymile.player.Player
import software.ralf.storymile.player.testing.FakePlaybackPreferences
import software.ralf.storymile.player.testing.PreviewTestPlayer
import software.ralf.storymile.podcast.EpisodeChapter
import software.ralf.storymile.podcast.testing.FakeSavedEpisodeRepository
import software.ralf.storymile.screen.LocalScreenSize
import software.ralf.storymile.screen.ScreenSize
import software.ralf.storymile.theme.StorymileTheme
import software.ralf.storymile.theme.testing.FakeThemeEnvironment

class PlaybackControlsRendererTest {
  private val preferences = FakePlaybackPreferences()
  private val chapterRepository = PlaybackTestChapters()
  private val queue = PlaybackTestQueue()
  private val sleepTimer = PlaybackTestSleepTimer()
  private val downloads = FakeDownloadRepository()
  private val downloadGate = FakeDownloadGate()
  private val savedEpisodes = FakeSavedEpisodeRepository(emptyList())

  private fun presenter(player: Player) =
    PlaybackPresenterImpl(
      player = player,
      preferences = preferences,
      queue = queue,
      savedEpisodes = savedEpisodes,
      downloads = downloads,
      downloadGate = downloadGate,
      chapterRepository = chapterRepository,
      sleepTimer = sleepTimer,
    )

  @Test
  fun `slider previews a drag and accepts a new seek while audio is waiting`() =
    runDesktopComposeUiTest(width = 400, height = 140) {
      val audio =
        object : PreviewTestPlayer() {
          override fun seekTo(positionMillis: Long) {
            super.seekTo(positionMillis)
            publishAudio(
              state.value.copy(
                requestedSeekPositionMillis = positionMillis,
                seekRequestId = state.value.seekRequestId + 1,
                playWhenReady = true,
                isReady = false,
                isPlaying = false,
              ),
            )
          }
        }
      audio.showPreview()
      val initial =
        audio.state.value.copy(
          positionMillis = 20_938,
          speed = 1.5f,
          durationMillis = 99_938,
          isDurationEstimated = true,
        )
      audio.publishAudio(initial)
      val presenter = presenter(audio)
      setContent {
        CompositionLocalProvider(
          LocalScreenSize provides ScreenSize.from(width = 400.dp, height = 140.dp),
        ) {
          StorymileTheme(environment = remember { FakeThemeEnvironment() }) {
            PlaybackControls.Seek(
              progress = checkNotNull(presenter.present(Unit).expanded).progress,
            )
          }
        }
      }

      val slider = onNodeWithTag("playback-seek")
      val duration = onNodeWithTag("playback-duration-expanded", useUnmergedTree = true)
      duration.assertTextEquals("1:40")
      onNodeWithText("2 min left", useUnmergedTree = true).assertIsDisplayed()
      onNodeWithTag("playback-position-expanded", useUnmergedTree = true).assertTextEquals("0:20")
      slider.performTouchInput {
        down(Offset(x = width * 0.2f, y = center.y))
        moveTo(Offset(x = width * 0.35f, y = center.y))
        moveTo(center)
      }
      val firstPreview = slider.seekProgress().current
      val firstTarget = firstPreview.roundToInt()
      onNodeWithText("${100 - firstTarget} sec left", useUnmergedTree = true).assertIsDisplayed()
      assertThat(firstPreview).isGreaterThan(40f)
      assertThat(firstPreview).isLessThan(60f)
      onNodeWithTag("playback-position-expanded", useUnmergedTree = true)
        .assertTextEquals(PlaybackControls.time(firstPreview.roundToInt()))
      runOnIdle {
        assertThat(audio.seekRequests).isEmpty()
        audio.publishAudio(
          initial.copy(
            positionMillis = 23_000,
            durationMillis = 120_938,
            isDurationEstimated = false,
          ),
        )
      }
      assertThat(slider.seekProgress().current).isEqualTo(firstPreview)
      assertThat(slider.seekProgress().range).isEqualTo(0f..100f)
      duration.assertTextEquals("1:40")

      // A late preference restore changes all labels, even while the media range is frozen.
      runOnIdle { preferences.setAdjustTimesForSpeed(true) }
      duration.assertTextEquals("1:06")
      val secondsLeft = kotlin.math.ceil((100 - firstTarget) / 1.5).toInt()
      onNodeWithText("$secondsLeft sec left", useUnmergedTree = true).assertIsDisplayed()
      onNodeWithTag("playback-position-expanded", useUnmergedTree = true)
        .assertTextEquals(PlaybackControls.time(firstPreview.roundToInt() * 2 / 3))
      slider.performTouchInput { up() }
      assertThat(slider.seekProgress().current).isEqualTo(firstTarget.toFloat())
      assertThat(slider.seekProgress().range).isEqualTo(0f..120f)
      duration.assertTextEquals("1:20")
      runOnIdle { assertThat(audio.seekRequests).isEqualTo(listOf(firstTarget * 1_000L)) }

      slider.performTouchInput {
        down(center)
        moveTo(Offset(x = width * 0.65f, y = center.y))
        moveTo(Offset(x = width * 0.8f, y = center.y))
      }
      val secondPreview = slider.seekProgress().current
      assertThat(secondPreview).isGreaterThan(firstPreview)
      runOnIdle { assertThat(audio.seekRequests).isEqualTo(listOf(firstTarget * 1_000L)) }

      slider.performTouchInput { up() }
      slider.performSemanticsAction(SemanticsActions.SetProgress) { assertThat(it(90f)).isTrue() }
      assertThat(slider.seekProgress().current).isEqualTo(90f)
      runOnIdle {
        assertThat(audio.seekRequests)
          .isEqualTo(listOf(firstTarget * 1_000L, secondPreview.roundToInt() * 1_000L, 90_000L))
      }
    }

  @Test
  fun `an unknown duration allows rewinding through played audio until the length arrives`() {
    val audio = PreviewTestPlayer().apply { showPreview() }
    val overrun =
      audio.state.value.copy(
        positionMillis = 3_740_000,
        durationMillis = 0,
        seekablePositionMillis = 3_750_000,
      )
    audio.publishAudio(overrun)
    renderPlayback(width = 390, height = 900, audio = audio) {
      val slider = onNodeWithTag("playback-seek")
      val duration = onNodeWithTag("playback-duration-expanded", useUnmergedTree = true)
      val elapsed = onNodeWithTag("playback-position-expanded", useUnmergedTree = true)
      duration.assertTextEquals("–:––")
      onNodeWithText("In progress", useUnmergedTree = true).assertIsDisplayed()
      elapsed.assertTextEquals("62:20")
      assertThat(slider.seekProgress().range).isEqualTo(0f..3_750f)
      slider.performSemanticsAction(SemanticsActions.SetProgress) {
        assertThat(it(3_600f)).isTrue()
      }
      runOnIdle {
        assertThat(audio.seekRequests).isEqualTo(listOf(3_600_000L))
        audio.publishAudio(overrun.copy(positionMillis = 3_600_000))
      }
      elapsed.assertTextEquals("60:00")
      duration.assertTextEquals("–:––")
      assertThat(slider.seekProgress().range).isEqualTo(0f..3_750f)

      // A seek preview can temporarily lead both the last confirmed position and a reported length.
      runOnIdle {
        audio.publishAudio(
          overrun.copy(durationMillis = 3_732_000, requestedSeekPositionMillis = 3_780_000),
        )
      }
      elapsed.assertTextEquals("63:00")
      duration.assertTextEquals("–:––")
      assertThat(slider.seekProgress().current).isEqualTo(3_780f)
      assertThat(slider.seekProgress().range).isEqualTo(0f..3_780f)
      runOnIdle { audio.publishAudio(overrun.copy(durationMillis = 3_900_000)) }
      duration.assertTextEquals("65:00")
      assertThat(slider.seekProgress().range).isEqualTo(0f..3_900f)
    }
  }

  @Test
  fun `only confirmed completion shows played even when duration ends between slider ticks`() {
    val audio = PreviewTestPlayer().apply { showPreview() }
    val ended =
      audio.state.value.copy(
        positionMillis = 99_938,
        durationMillis = 99_938,
        isPlaying = false,
        isComplete = true,
      )
    audio.publishAudio(ended)
    renderPlayback(width = 390, height = 900, audio = audio) {
      onNodeWithText("Played", useUnmergedTree = true).assertIsDisplayed()
      val slider = onNodeWithTag("playback-seek")
      slider.performTouchInput {
        down(Offset(x = width - 24.dp.toPx(), y = center.y))
        moveTo(Offset(x = width * 0.75f, y = center.y))
        moveTo(center)
      }
      assertThat(slider.seekProgress().current).isLessThan(70f)
      onNodeWithText("Played", useUnmergedTree = true).assertDoesNotExist()
      slider.performTouchInput { up() }
    }
  }

  @Test
  fun `the smallest tablet mini-player keeps the remaining time beside the boat`() {
    renderPlayback(width = 600, height = 760) { expanded ->
      runOnIdle { expanded.value = false }
      val label = onNodeWithText("30 min left", useUnmergedTree = true).assertIsDisplayed()
      val layouts = mutableListOf<TextLayoutResult>()
      label.performSemanticsAction(SemanticsActions.GetTextLayoutResult) {
        assertThat(it(layouts)).isTrue()
      }
      assertThat(layouts.single().isLineEllipsized(0)).isFalse()
    }
  }

  @Test
  fun `outlined boat grows during a drag and eases back without resizing the slider thumb`() {
    renderPlayback(width = 480, height = 812) {
      val slider = onNodeWithTag("playback-seek")
      val thumb = onNodeWithTag("playback-seek-thumb-expanded", useUnmergedTree = true)

      // Sample the white tips over the track, clear of the player background in either theme.
      fun outlineWidth(): Int {
        val pixels = thumb.captureToImage().toPixelMap()
        val rows = pixels.height / 4 until pixels.height * 3 / 4
        val tips = (0 until pixels.width).filter { x -> rows.any { y -> pixels[x, y].red > 0.95f } }
        return tips.last() - tips.first() + 1
      }

      val resting = outlineWidth()
      val slot = thumb.fetchSemanticsNode().size
      val start =
        thumb.fetchSemanticsNode().boundsInRoot.center -
          slider.fetchSemanticsNode().boundsInRoot.topLeft
      slider.performTouchInput {
        down(start)
        moveTo(center)
        moveTo(Offset(x = width * 0.75f, y = center.y))
      }
      val dragging = outlineWidth()
      assertThat(dragging).isGreaterThan(resting)
      assertThat(thumb.fetchSemanticsNode().size).isEqualTo(slot)

      mainClock.autoAdvance = false
      try {
        runOnUiThread { slider.performTouchInput { up() } }
        mainClock.advanceTimeBy(112)
        assertThat(outlineWidth()).isStrictlyBetween(resting, dragging)
        mainClock.advanceTimeBy(250)
        assertThat(outlineWidth()).isEqualTo(resting)
      } finally {
        mainClock.autoAdvance = true
      }
    }
  }

  @Test
  fun `releasing the seek thumb keeps its position until the latest request is published`() =
    runDesktopComposeUiTest(width = 400, height = 140) {
      val audio = PreviewTestPlayer().apply { showPreview() }
      val initial = audio.state.value.copy(positionMillis = 20_000, durationMillis = 100_000)
      audio.publishAudio(initial)
      val presenter = presenter(audio)
      val requests = mutableListOf<Int>()
      setContent {
        CompositionLocalProvider(
          LocalScreenSize provides ScreenSize.from(width = 400.dp, height = 140.dp),
        ) {
          StorymileTheme(environment = remember { FakeThemeEnvironment() }) {
            val model = checkNotNull(presenter.present(Unit).expanded).progress
            PlaybackControls.Seek(
              progress =
                model.copy(
                  onSeek = { positionSeconds ->
                    requests += positionSeconds
                    requests.size
                  },
                ),
            )
          }
        }
      }

      val slider = onNodeWithTag("playback-seek")
      val thumb = onNodeWithTag("playback-seek-thumb-expanded", useUnmergedTree = true)
      val elapsed = onNodeWithTag("playback-position-expanded", useUnmergedTree = true)
      slider.performTouchInput {
        down(Offset(x = width * 0.2f, y = center.y))
        moveTo(Offset(x = width * 0.5f, y = center.y))
        moveTo(Offset(x = width * 0.8f, y = center.y))
      }
      val firstPreview = slider.seekProgress().current
      val thumbCenter = thumb.fetchSemanticsNode().boundsInRoot.center.x
      slider.performTouchInput { up() }

      assertThat(slider.seekProgress().current).isEqualTo(firstPreview)
      assertThat(thumb.fetchSemanticsNode().boundsInRoot.center.x).isEqualTo(thumbCenter)
      elapsed.assertTextEquals(PlaybackControls.time(firstPreview.roundToInt()))

      slider.performTouchInput {
        down(Offset(x = width * 0.8f, y = center.y))
        moveTo(Offset(x = width * 0.6f, y = center.y))
        moveTo(Offset(x = width * 0.4f, y = center.y))
      }
      val secondPreview = slider.seekProgress().current
      assertThat(secondPreview).isLessThan(firstPreview)
      slider.performTouchInput { up() }

      val firstTarget = firstPreview.roundToInt()
      val secondTarget = secondPreview.roundToInt()
      runOnIdle {
        assertThat(requests).isEqualTo(listOf(firstTarget, secondTarget))
        audio.publishAudio(initial.copy(positionMillis = firstTarget * 1_000L, seekRequestId = 1))
      }
      assertThat(slider.seekProgress().current).isEqualTo(secondPreview)
      elapsed.assertTextEquals(PlaybackControls.time(secondTarget))

      runOnIdle {
        audio.publishAudio(
          initial.copy(positionMillis = (secondTarget + 1) * 1_000L, seekRequestId = 2),
        )
      }
      assertThat(slider.seekProgress().current).isEqualTo((secondTarget + 1).toFloat())
    }

  @Test
  fun `brief buffering skips the boat and an interrupted boat morph settles on play`() =
    runDesktopComposeUiTest(width = 96, height = 96) {
      val audio = PreviewTestPlayer().apply { showPreview() }
      val playing = audio.state.value
      val paused = playing.copy(isPlaying = false)
      val waiting = paused.copy(playWhenReady = true)
      audio.publishAudio(paused)
      val button = renderPlayPause(audio)
      val play = button.glyphPixels()
      val noBuffering = SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription)
      val buffering =
        SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Buffering")
      mainClock.autoAdvance = false
      try {
        runOnUiThread { audio.publishAudio(playing) }
        mainClock.advanceTimeBy(600)
        val pause = button.glyphPixels()
        runOnUiThread { audio.publishAudio(waiting) }
        mainClock.advanceTimeBy(160)
        button.assertContentDescriptionEquals("Pause").assert(noBuffering)
        assertThat(button.glyphPixels()).isEqualTo(pause)

        runOnUiThread { audio.publishAudio(playing) }
        mainClock.advanceTimeBy(32)
        runOnUiThread { audio.publishAudio(waiting) }
        mainClock.advanceTimeBy(200)
        button.assertContentDescriptionEquals("Pause").assert(noBuffering)
        assertThat(button.glyphPixels()).isEqualTo(pause)

        mainClock.advanceTimeBy(1_000)
        button.assertContentDescriptionEquals("Pause").assert(buffering)
        val boat = button.glyphPixels()
        assertThat(boat).isNotEqualTo(pause)
        mainClock.advanceTimeBy(240)
        assertThat(button.glyphPixels()).isNotEqualTo(boat)

        runOnUiThread { audio.publishAudio(playing) }
        mainClock.advanceTimeBy(64)
        button.assertContentDescriptionEquals("Pause").assert(noBuffering)
        assertThat(button.glyphPixels()).isNotEqualTo(pause)
        runOnUiThread { audio.publishAudio(paused) }
        mainClock.advanceTimeBy(1_000)
        button.assertContentDescriptionEquals("Play").assert(noBuffering)
        assertThat(button.glyphPixels()).isEqualTo(play)
      } finally {
        mainClock.autoAdvance = true
      }
    }

  @Test
  fun `disabled motion shows a still boat that can cancel pending playback`() =
    runDesktopComposeUiTest(
      width = 96,
      height = 96,
      effectContext =
        object : MotionDurationScale {
          override val scaleFactor = 0f
        },
    ) {
      val audio = PreviewTestPlayer().apply { showPreview() }
      val paused = audio.state.value.copy(isPlaying = false)
      audio.publishAudio(paused)
      val button = renderPlayPause(audio)
      val play = button.glyphPixels()
      mainClock.autoAdvance = false
      try {
        runOnUiThread { audio.publishAudio(paused.copy(playWhenReady = true)) }
        mainClock.advanceTimeBy(160)
        button.assertContentDescriptionEquals("Pause")
        assertThat(button.glyphPixels()).isEqualTo(play)
        mainClock.advanceTimeBy(300)
        button.assert(
          SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Buffering"),
        )
        val boat = button.glyphPixels()
        assertThat(boat).isNotEqualTo(play)
        mainClock.advanceTimeBy(240)
        assertThat(button.glyphPixels()).isEqualTo(boat)
        button.performSemanticsAction(SemanticsActions.OnClick)
        runOnIdle { assertThat(audio.toggleCount).isEqualTo(1) }
        runOnUiThread { audio.publishAudio(paused) }
        mainClock.advanceTimeBy(160)
        button.assertContentDescriptionEquals("Play")
        assertThat(button.glyphPixels()).isEqualTo(play)
      } finally {
        mainClock.autoAdvance = true
      }
    }

  @Test
  fun `the speed sheet stays with its show as the queue advances`() {
    val audio = PreviewTestPlayer().apply { showPreview() }
    val initial = audio.state.value
    val next = initial.queuedEpisodes[1]
    renderPlayback(width = 390, height = 900, audio = audio) {
      onNodeWithTag("playback-speed").performScrollTo().performClick()
      onNodeWithTag("playback-speed-sheet").assertIsDisplayed()
      runOnIdle { audio.publishAudio(initial.copy(episode = next)) }
      onNodeWithTag("playback-speed-sheet").assertIsDisplayed()

      runOnIdle {
        audio.publishAudio(
          initial.copy(episode = next.copy(feedUrl = "https://example.test/other.xml")),
        )
      }
      onNodeWithTag("playback-speed-sheet").assertDoesNotExist()
    }
  }

  @Test
  fun `hovering over end of episode highlights the row evenly`() {
    renderPlayback(width = 480, height = 812) {
      onNodeWithTag("playback-sleep").performScrollTo().performClick()
      onNodeWithTag("playback-option-sleep-45").performClick()
      val end = onNodeWithTag("playback-option-sleep-end")
      val idle = end.captureToImage().toPixelMap()
      runOnUiThread { end.performMouseInput { moveTo(center) } }
      val hovered = end.captureToImage().toPixelMap()

      // Compare the fill just inside the outline with the middle, clear of the label and icon.
      val x = hovered.width * 2 / 3
      val y = hovered.height / 2
      assertThat(hovered[x, y]).isNotEqualTo(idle[x, y])
      assertThat(hovered[x, hovered.height / 8]).isEqualTo(hovered[x, y])
    }
  }

  @Test
  fun `sleep presets track the chosen duration while the countdown rounds up`() {
    renderPlayback(width = 320, height = 420) {
      onNodeWithTag("playback-sleep").performScrollTo().performClick()
      val time = onNodeWithTag("playback-sleep-time")
      val extend = onNodeWithTag("playback-sleep-extend")
      val cancel = onNodeWithTag("playback-sleep-cancel")
      time.assertTextEquals("Off")
      extend.assertIsNotEnabled()
      cancel.assertIsNotEnabled()

      val preset = onNodeWithTag("playback-option-sleep-30")
      preset.performScrollTo().performClick()
      time.assertTextEquals("30:00")
      runOnIdle { sleepTimer.tick(15.minutes - 200.milliseconds) }
      time.assertTextEquals("15:00")
      preset.assertIsSelected()
      onNodeWithTag("playback-option-sleep-15").assertIsNotSelected()
      extend.performScrollTo().performClick()
      time.assertTextEquals("20:00")
      preset.assertIsNotSelected()
      onNodeWithTag("playback-option-sleep-end").performScrollTo().performClick().assertIsSelected()
      time.assertTextEquals("At end")
      extend.assertIsNotEnabled()
      cancel.performScrollTo().performClick()
      time.assertTextEquals("Off")
    }
  }

  @Test
  fun `playback can retry and cancel transfers and hides the control where unavailable`() {
    renderPlayback(width = 390, height = 900) {
      fun show(status: Status) {
        runOnIdle {
          val state = downloads.state.value
          val row = state.downloads.single().copy(status = status)
          downloads.setState(state.copy(downloads = listOf(row)))
        }
      }

      val download = onNodeWithTag("playback-download")
      download.performScrollTo().assertContentDescriptionEquals("Download episode").performClick()
      show(Status.Failed(DownloadFailure.NETWORK))
      download.assertContentDescriptionEquals("Retry download").performClick()
      download.assertContentDescriptionEquals("Cancel download")
      show(Status.WaitingForWifi)
      download.assertContentDescriptionEquals("Waiting for Wi-Fi. Cancel download")
      show(Status.WaitingForNetwork)
      download.assertContentDescriptionEquals("Waiting for connection. Cancel download")
      show(Status.Downloading(bytes = 64, total = 128))
      download.assertContentDescriptionEquals("Cancel download")
      show(Status.Retrying(at = Instant.DISTANT_FUTURE, canRetryNow = false))
      download.assertContentDescriptionEquals("Retrying automatically").assertIsNotEnabled()
      show(Status.Retrying(Instant.DISTANT_FUTURE))
      download.assertContentDescriptionEquals("Retry download now").performClick()
      download.assertContentDescriptionEquals("Cancel download").performClick()
      download.assertContentDescriptionEquals("Download episode")
      runOnIdle { downloadGate.setAccess(Access.UNAVAILABLE) }
      download.assertDoesNotExist()
    }
  }

  @Test
  fun `optional controls display their state after reopening playback`() {
    renderPlayback(width = 390, height = 900) { expanded ->
      onNodeWithTag("playback-bookmark").performScrollTo().performClick()
      val download = onNodeWithTag("playback-download")
      download.performClick().assertContentDescriptionEquals("Cancel download")
      runOnIdle {
        val state = downloads.state.value
        val completed = state.downloads.single().copy(status = Status.Complete(128))
        downloads.setState(state.copy(downloads = listOf(completed)))
      }
      onNodeWithTag("playback-sleep").performScrollTo().performClick()
      onNodeWithTag("playback-option-sleep-30").performClick()

      runOnIdle { expanded.value = false }
      onNodeWithTag("playback-bar-play-pause").assertIsDisplayed()
      onNodeWithContentDescription("Downloaded", useUnmergedTree = true).assertDoesNotExist()
      runOnIdle { expanded.value = true }

      onNodeWithTag("playback-bookmark").assertIsOn()
      download.assertIsOn().assertContentDescriptionEquals("Downloaded")
      onNodeWithText("Downloaded").assertDoesNotExist()
      download.performTouchInput { click() }
      onNodeWithText("Downloaded").assertIsDisplayed()
      waitUntilDoesNotExist(matcher = hasText("Downloaded"), timeoutMillis = 5_000)
      download.assertIsOn()
      onNodeWithTag("playback-sleep").assertTextContains("30:00")

      onNodeWithTag("playback-queue").performScrollTo().performClick()
      onNode(
          matcher =
            hasContentDescription("Downloaded") and
              hasAnyAncestor(hasTestTag("playback-option-episode-0")),
          useUnmergedTree = true,
        )
        .assertIsDisplayed()
    }
  }

  @Test
  fun `the empty chapter hint expires and gives way to chapters as soon as they load`() {
    val audio = PreviewTestPlayer().apply { showPreview() }
    val episode = checkNotNull(audio.state.value.episode)
    renderPlayback(width = 480, height = 812, audio = audio) {
      val button = onNodeWithTag("playback-chapters")
      val message = "This episode has no chapters."
      val hint = onNodeWithText(message)
      val artwork = onNodeWithTag("playback-artwork-expanded")
      val bounds = artwork.getUnclippedBoundsInRoot()
      assertThat(button.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        .isEqualTo(message)
      hint.assertDoesNotExist()
      button.performClick()
      hint.assertIsDisplayed()
      assertThat(artwork.getUnclippedBoundsInRoot()).isEqualTo(bounds)
      waitUntilDoesNotExist(matcher = hasText(message), timeoutMillis = 5_000)

      button.performClick()
      hint.assertIsDisplayed()
      runOnIdle {
        chapterRepository.chapters(episode).value =
          listOf(EpisodeChapter(title = "Intro", start = 0.seconds))
      }
      hint.assertDoesNotExist()
      button.performClick()
      onNodeWithTag("playback-chapter-0").assertIsDisplayed()
    }
  }

  @Test
  fun `chapter gaps follow the actual times without snapping the seek thumb`() {
    val audio = PreviewTestPlayer()
    audio.showPreview(
      chapters = listOf(0, 25, 80).map { EpisodeChapter(title = null, start = it.seconds) },
    )
    audio.publishAudio(audio.state.value.copy(positionMillis = 5_000L, durationMillis = 100_000L))

    renderPlayback(width = 480, height = 812, audio = audio) {
      val track = onNodeWithTag("playback-seek-track-expanded", useUnmergedTree = true)
      val pixels = track.captureToImage().toPixelMap()
      // Chapter notches follow the thumb's travel and leave the text line intact.
      val thumb = onNodeWithTag("playback-seek-thumb-expanded", useUnmergedTree = true)
      val inset = thumb.fetchSemanticsNode().size.width / 2
      fun colorAt(percent: Int) =
        pixels[inset + (pixels.width - 2 * inset) * percent / 100, pixels.height - 2]

      val gap = colorAt(25)
      assertThat(colorAt(80)).isEqualTo(gap)
      assertThat(colorAt(50)).isNotEqualTo(gap)
      assertThat(colorAt(15)).isNotEqualTo(colorAt(50))
      onNodeWithTag("playback-seek").performSemanticsAction(SemanticsActions.SetProgress) {
        assertThat(it(42f)).isTrue()
      }
      runOnIdle { assertThat(audio.seekRequests).isEqualTo(listOf(42_000L)) }
    }
  }

  @Test
  fun `the chapter pane follows the thumb in both directions before seeking on release`() {
    val audio = PreviewTestPlayer()
    audio.showPreview(
      chapters = List(12) { EpisodeChapter(title = null, start = (it * 200).seconds) },
    )
    renderPlayback(width = 1090, height = 754, audio = audio) {
      onNodeWithTag("playback-chapters").performScrollTo().performClick()
      onNodeWithTag("playback-chapter-3").assertIsSelected()
      val slider = onNodeWithTag("playback-seek")
      slider.performTouchInput {
        down(Offset(x = width * 0.3f, y = center.y))
        moveTo(center)
        moveTo(centerRight)
      }
      onNodeWithTag("playback-chapter-11").assertIsDisplayed().assertIsSelected()
      slider.performTouchInput { moveTo(centerLeft) }
      onNodeWithTag("playback-chapter-0").assertIsDisplayed().assertIsSelected()
      runOnIdle { assertThat(audio.seekRequests).isEmpty() }

      slider.performTouchInput { up() }
      runOnIdle { assertThat(audio.seekRequests).isEqualTo(listOf(0L)) }
      onNodeWithTag("playback-chapter-0").assertIsSelected()
    }
  }

  @Test
  fun `the chapter link respects gaps while dragging and resets after a rejected seek`() {
    val audio = PreviewTestPlayer()
    audio.showPreview(
      chapters =
        listOf(
          EpisodeChapter(title = "Intro", start = 0.seconds, end = 900.seconds),
          EpisodeChapter(title = "Interview", start = 1500.seconds),
        ),
    )
    // Keep the player at its original position even when it receives a seek.
    audio.publishAudio(audio.state.value)
    renderPlayback(width = 1090, height = 754, audio = audio) {
      val link = onNodeWithTag("playback-current-chapter")
      link.assertTextContains("Intro")
      val slider = onNodeWithTag("playback-seek")
      slider.performTouchInput {
        down(Offset(x = width * 0.3f, y = center.y))
        moveTo(Offset(x = width * 0.4f, y = center.y))
        moveTo(center)
      }
      link.assertDoesNotExist()
      slider.performTouchInput { moveTo(Offset(x = width * 0.8f, y = center.y)) }
      link.assertTextContains("Interview").assertContentDescriptionEquals("Chapter 2 of 2")
      runOnIdle { assertThat(audio.seekRequests).isEmpty() }

      slider.performTouchInput { up() }
      link.assertTextContains("Intro")
    }
  }

  @Test
  fun `long titles leave room for artwork and a chapter link above the slider`() {
    val chapterTitle = "Finding a quieter stretch of the coast ".repeat(6)
    val audio = PreviewTestPlayer()
    audio.showPreview(chapters = listOf(EpisodeChapter(title = chapterTitle, start = 0.seconds)))
    val initial = audio.state.value
    val current = checkNotNull(initial.episode)
    val episode =
      current.copy(
        podcastTitle = "Stories from the coast ".repeat(6),
        episode = current.episode.copy(title = "The art of slowing down ".repeat(8)),
      )
    audio.publishAudio(initial.copy(episode = episode))

    renderPlayback(width = 480, height = 812, audio = audio) {
      val artwork =
        onNodeWithTag("playback-artwork-expanded").assertIsDisplayed().getUnclippedBoundsInRoot()
      assertThat(artwork.bottom - artwork.top).isGreaterThanOrEqualTo(250.dp)
      assertThat(onNodeWithTag("playback-title-expanded").lineCount()).isEqualTo(2)
      assertThat(onNodeWithText(chapterTitle, useUnmergedTree = true).lineCount()).isEqualTo(1)

      val link = onNodeWithTag("playback-current-chapter").assertIsDisplayed()
      val slider = onNodeWithTag("playback-seek").assertIsDisplayed()
      assertThat(link.getUnclippedBoundsInRoot().bottom)
        .isLessThanOrEqualTo(slider.getUnclippedBoundsInRoot().top)
      link.performClick()
      onNodeWithTag("playback-chapters-sheet").assertIsDisplayed()
      onNodeWithTag("playback-chapter-0").assertTextContains(chapterTitle)
    }
  }

  @Test
  fun `chapter arrows seek to adjacent starts and stop at the episode boundaries`() {
    val audio = PreviewTestPlayer()
    audio.showPreview(
      chapters =
        listOf(
          EpisodeChapter(title = "Intro", start = 0.seconds),
          EpisodeChapter(title = "Interview", start = 600.25.seconds),
          EpisodeChapter(title = "Credits", start = 900.seconds),
        ),
    )
    // Pause midway through the interview. Previous should jump directly to the intro.
    audio.togglePlayback()

    renderPlayback(width = 360, height = 720, audio = audio) {
      val previous =
        onNodeWithTag("playback-previous-chapter")
          .assertContentDescriptionEquals("Previous chapter")
      val next =
        onNodeWithTag("playback-next-chapter").assertContentDescriptionEquals("Next chapter")
      val link = onNodeWithTag("playback-current-chapter")
      link.assertTextContains("Interview")
      previous.performClick()
      link.assertTextContains("Intro")
      previous.assertIsNotEnabled()
      next.performClick()
      link.assertTextContains("Interview")
      next.performClick()
      link.assertTextContains("Credits")
      next.assertIsNotEnabled()
      onNodeWithTag("playback-chapters-list").assertDoesNotExist()
      runOnIdle {
        assertThat(audio.seekRequests).isEqualTo(listOf(0L, 600_250L, 900_000L))
        assertThat(audio.state.value.isPlaying).isFalse()
      }
    }
  }

  @Test
  fun `player panes share the same slide animation and switch without moving the controls`() {
    val audio = PreviewTestPlayer()
    audio.showPreview(chapters = listOf(EpisodeChapter(title = "Intro", start = 0.seconds)))
    // At this size a wider chapter pane used to flip the player to a stacked layout.
    renderPlayback(width = 1100, height = 732, audio = audio) {
      fun frame(panel: String) =
        listOf(
            "$panel-pane",
            "artwork-expanded",
            "bookmark",
            "current-chapter",
            "seek",
            "play-pause",
            "queue",
            "chapters",
            "description",
          )
          .map {
            onNodeWithTag("playback-$it").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
          }

      waitForIdle()
      mainClock.autoAdvance = false
      try {
        onNodeWithTag("playback-queue").performClick()
        mainClock.advanceTimeBy(208)
        val opening = frame("queue")
        mainClock.advanceTimeBy(500)
        val open = frame("queue")
        assertThat(opening.first().width).isStrictlyBetween(0f, open.first().width)

        onNodeWithTag("playback-queue-close").performClick()
        mainClock.advanceTimeBy(160)
        val closing = frame("queue")
        mainClock.advanceTimeBy(500)
        onNodeWithTag("playback-queue-pane").assertDoesNotExist()

        onNodeWithTag("playback-chapters").performClick()
        mainClock.advanceTimeBy(208)
        assertThat(frame("chapters")).isEqualTo(opening)
        mainClock.advanceTimeBy(500)
        assertThat(frame("chapters")).isEqualTo(open)

        onNodeWithTag("playback-queue").performClick()
        mainClock.advanceTimeByFrame()
        assertThat(frame("queue")).isEqualTo(open)
        onNodeWithTag("playback-chapters-pane").assertDoesNotExist()
        onNodeWithTag("playback-description").performClick()
        mainClock.advanceTimeByFrame()
        assertThat(frame("description")).isEqualTo(open)
        onNodeWithTag("playback-queue-pane").assertDoesNotExist()
        onNodeWithTag("playback-current-chapter").performClick()
        mainClock.advanceTimeByFrame()
        assertThat(frame("chapters")).isEqualTo(open)
        onNodeWithTag("playback-description-pane").assertDoesNotExist()

        onNodeWithTag("playback-chapters-close").performClick()
        mainClock.advanceTimeBy(160)
        assertThat(frame("chapters")).isEqualTo(closing)
      } finally {
        mainClock.autoAdvance = true
      }
    }
  }

  @Test
  fun `advancing to an episode without readable notes removes the description and its button`() {
    val audio = PreviewTestPlayer().apply { showPreview() }
    renderPlayback(width = 360, height = 720, audio = audio) {
      val button = onNodeWithTag("playback-description")
      button.performScrollTo().performClick()
      val sheet = onNodeWithTag("playback-description-sheet").assertIsDisplayed()

      val next = audio.state.value.queuedEpisodes[1]
      val episode = next.copy(episode = next.episode.copy(description = "<p>&nbsp;</p>"))
      runOnIdle { audio.publishAudio(Player.State(episode = episode, isPlaying = true)) }
      sheet.assertDoesNotExist()
      button.assertDoesNotExist()
    }
  }

  @Test
  fun `auto advance removes the old chapter pane before the next episode can receive a tap`() {
    val audio = PreviewTestPlayer()
    val chapters = listOf(EpisodeChapter(title = "Intro", start = 0.seconds))
    audio.showPreview(chapters = chapters)
    renderPlayback(width = 900, height = 600, audio = audio) {
      onNodeWithTag("playback-chapters").performScrollTo().performClick()
      onNodeWithTag("playback-chapter-0").assertIsDisplayed()
      mainClock.autoAdvance = false
      try {
        val next = audio.state.value.queuedEpisodes[1]
        val episode = next.copy(episode = next.episode.copy(chapters = chapters))
        runOnUiThread { audio.publishAudio(Player.State(episode = episode, isPlaying = true)) }
        // Sample during the normal 450 ms exit animation, while a stale row would still be visible.
        mainClock.advanceTimeBy(160)
        onNodeWithTag("playback-chapters-pane").assertDoesNotExist()
      } finally {
        mainClock.autoAdvance = true
      }
      onNodeWithTag("playback-chapters").performScrollTo().performClick()
      onNodeWithTag("playback-chapter-0").assertIsDisplayed()
    }
  }

  @Test
  fun `the queue sidebar stays open for consecutive episode selections`() {
    renderPlayback(width = 1100, height = 732) {
      onNodeWithTag("playback-queue").performClick()
      for (index in listOf(2, 1)) {
        val row = onNodeWithTag("playback-option-episode-$index")
        row.performClick()
        onNodeWithTag("playback-queue-pane").assertIsDisplayed()
        row.assertIsDisplayed().assertIsSelected()
      }
    }
  }

  @Test
  fun `short windows can scroll to the last chapter and select it`() {
    for (width in listOf(360, 900)) {
      val audio = PreviewTestPlayer()
      audio.showPreview(
        chapters = List(8) { EpisodeChapter(title = null, start = (it * 300).seconds) },
      )
      renderPlayback(width = width, height = 480, audio = audio) {
        onNodeWithTag("playback-current-chapter").performScrollTo().performClick()
        onNodeWithTag("playback-chapter-7").assertDoesNotExist()
        onNodeWithTag("playback-chapters-list").performScrollToIndex(7)
        onNodeWithTag("playback-chapter-7").performClick()
        if (width == 360) {
          onNodeWithTag("playback-chapters-sheet").assertDoesNotExist()
        } else {
          onNodeWithTag("playback-chapter-7").assertIsDisplayed().assertIsSelected()
          onNodeWithTag("playback-chapters-close").performClick()
        }
        onNodeWithTag("playback-current-chapter")
          .assertIsDisplayed()
          .assertContentDescriptionEquals("Chapter 8 of 8")
          .assertTextContains("Chapter 8")
      }
    }
  }

  private fun ComposeUiTest.renderPlayPause(audio: PreviewTestPlayer): SemanticsNodeInteraction {
    val presenter = presenter(audio)
    setContent {
      StorymileTheme(environment = remember { FakeThemeEnvironment() }) {
        val player = checkNotNull(presenter.present(Unit).expanded).player
        PlaybackControls.PlayPause(player = player)
      }
    }
    return onNodeWithTag("playback-play-pause")
  }

  private fun SemanticsNodeInteraction.glyphPixels(): List<Color> {
    val pixels = captureToImage().toPixelMap()
    // Only movement in the central glyph counts as a change.
    return buildList {
      for (y in pixels.height / 3 until pixels.height * 2 / 3) {
        for (x in pixels.width / 3 until pixels.width * 2 / 3) {
          add(pixels[x, y])
        }
      }
    }
  }

  private fun SemanticsNodeInteraction.seekProgress() =
    fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]

  private fun SemanticsNodeInteraction.lineCount(): Int {
    val layouts = mutableListOf<TextLayoutResult>()
    performSemanticsAction(SemanticsActions.GetTextLayoutResult) {
      assertThat(it(layouts)).isTrue()
    }
    return layouts.single().lineCount
  }

  private fun renderPlayback(
    width: Int,
    height: Int,
    audio: PreviewTestPlayer = PreviewTestPlayer().apply { showPreview() },
    test: ComposeUiTest.(MutableState<Boolean>) -> Unit,
  ) {
    runDesktopComposeUiTest(width = width, height = height) {
      val expanded = mutableStateOf(true)
      val presenter = presenter(audio)
      val screenSize = ScreenSize.from(width = width.dp, height = height.dp)
      setContent {
        val model = presenter.present(Unit)
        CompositionLocalProvider(LocalScreenSize provides screenSize) {
          StorymileTheme(environment = remember { FakeThemeEnvironment() }) {
            if (expanded.value) {
              PlaybackScreenRenderer().renderCompose(checkNotNull(model.expanded), Modifier)
            } else {
              PlaybackBarRenderer().renderCompose(checkNotNull(model.collapsed), Modifier)
            }
          }
        }
      }
      test(expanded)
    }
  }
}
