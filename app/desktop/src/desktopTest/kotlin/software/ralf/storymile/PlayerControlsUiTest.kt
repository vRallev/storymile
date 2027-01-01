package software.ralf.storymile

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThan
import assertk.assertions.isNotEqualTo
import assertk.assertions.isTrue
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds
import software.ralf.app.platform.robot.composeRobot
import software.ralf.app.platform.robot.robot
import software.ralf.app.platform.robot.waitUntilCatching
import software.ralf.storymile.player.PlaybackSpeed
import software.ralf.storymile.player.PlayerRobot
import software.ralf.storymile.tabs.TabsPresenter

class PlayerControlsUiTest {
  private val uiTestRule = DesktopUiTestRule(withEpisodes = true)

  @Test
  fun `the playback time switch updates both players and keeps chapter seeks in media time`() {
    uiTestRule.runRobotTest(windowSize = DesktopWindowSizes.desktop) {
      robot<PlayerRobot> { showChapterPreview() }
      runOnUiThread { onNodeWithTag("tab-profile").performClick() }
      val setting = hasTestTag("settings-adjust-times-for-speed")
      waitUntilAtLeastOneExists(matcher = setting, timeoutMillis = 5_000)
      val position = onNodeWithTag("playback-position-collapsed", useUnmergedTree = true)
      val duration = onNodeWithTag("playback-duration-collapsed", useUnmergedTree = true)
      position.assertTextContains("12:34")
      duration.assertTextContains("42:18")

      runOnUiThread { onNode(setting).assertIsOff().performClick() }
      // This show overrides the profile's default at 1.2×.
      waitUntilCatching("player shows listening time", timeout = 3.seconds) {
        position.assertTextContains("10:28")
        duration.assertTextContains("35:15")
      }
      composeRobot<AppShellRobot> { openPlayback() }
      seePlayerText("10:28")
      runOnUiThread { onNodeWithTag("playback-speed").performClick() }
      setSpeedAndDismiss(2f)
      seePlayerText("6:17")
      seePlayerText("21:09")

      openChapters()
      onNodeWithTag("playback-chapter-1").assertIsSelected().assertTextContains("06:17")
      runOnUiThread { onNodeWithTag("playback-chapter-2").performClick() }
      robot<PlayerRobot> {
        seeCommands(toggles = 0, seeks = listOf(1_690_000L), speeds = listOf(2f))
      }
    }
  }

  @Test
  fun `episode chapters show the current section and seek without resuming playback`() {
    uiTestRule.runRobotTest(
      windowSize = DpSize(width = 412.dp, height = 916.dp),
      darkTheme = false,
    ) {
      openChapterPreview()
      onNodeWithTag("app-shell").captureToImage().saveScreenshot("chapters-after")
      openChapters()
      val sheet = hasTestTag("playback-chapters-sheet")
      onNode(sheet).assertIsDisplayed()
      onNodeWithTag("playback-chapter-0")
        .assertTextContains("A quiet beginning")
        .assertIsDisplayed()
      seeCurrentChapter()
      onNodeWithTag("playback-chapter-2")
        .assertTextContains("Making space")
        .assertTextContains("28:10")
      onNode(isRoot() and hasAnyDescendant(sheet)).captureToImage().saveScreenshot("chapters-phone")

      runOnUiThread { onNodeWithTag("playback-chapters-close").performClick() }
      waitUntilDoesNotExist(matcher = sheet, timeoutMillis = 5_000)
      val playPause = onNodeWithTag("playback-play-pause")
      runOnUiThread { playPause.performClick() }
      playPause.assertContentDescriptionEquals("Play")
      openChapters()
      runOnUiThread { onNodeWithTag("playback-chapter-2").performClick() }
      waitUntilDoesNotExist(matcher = sheet, timeoutMillis = 5_000)
      seePlayerText("28:10")
      playPause.assertContentDescriptionEquals("Play")
      openChapters()
      onNodeWithTag("playback-chapter-2").assertIsSelected()
    }
  }

  @Test
  fun `episode chapters stay open across window changes and Escape returns to playback`() {
    val size = mutableStateOf(DpSize(width = 1440.dp, height = 800.dp))
    uiTestRule.runRobotTest(windowSize = size.value, darkTheme = false, contentSize = size) {
      openChapterPreview()
      openChapters()
      val pane = hasTestTag("playback-chapters-pane")
      onNode(pane).assertIsDisplayed()
      seeCurrentChapter()
      onNodeWithTag("app-shell").captureToImage().saveScreenshot("chapters-desktop")

      runOnIdle { size.value = DpSize(width = 412.dp, height = 780.dp) }
      onNodeWithTag("playback-chapters-sheet").assertIsDisplayed()
      seeCurrentChapter()
      runOnIdle { size.value = DpSize(width = 1024.dp, height = 680.dp) }
      onNode(pane).assertIsDisplayed()
      onNodeWithTag("playback-chapters-close").assertIsDisplayed()
      seeCurrentChapter()
      onNodeWithTag("app-shell").captureToImage().saveScreenshot("chapters-tablet")
      runOnUiThread { onNodeWithTag("playback-screen").performKeyInput { pressKey(Key.Escape) } }
      waitUntilDoesNotExist(matcher = pane, timeoutMillis = 5_000)
      onNodeWithTag("playback-screen").assertIsDisplayed()
      seePlayerText("12:34")
    }
  }

  @Test
  fun `the episode description moves from a phone sheet to the tablet pane`() {
    val size = mutableStateOf(DpSize(width = 390.dp, height = 760.dp))
    uiTestRule.runRobotTest(windowSize = DesktopWindowSizes.tablet, contentSize = size) {
      composeRobot<AppShellRobot> { openPlayback() }
      val description = onNodeWithTag("playback-description")
      val chapters = onNodeWithTag("playback-chapters")
      val notes = hasText("Show notes for The art of slowing down.")
      runOnUiThread {
        description.performScrollTo().assertTextContains("Description")
      }
      val bounds = description.fetchSemanticsNode().boundsInRoot
      val previous = chapters.fetchSemanticsNode().boundsInRoot
      assertThat(bounds.top).isEqualTo(previous.top)
      assertThat(bounds.left).isGreaterThan(previous.right)
      runOnUiThread { description.performClick() }
      val sheet = hasTestTag("playback-description-sheet")
      onNode(notes and hasAnyAncestor(sheet)).assertIsDisplayed()
      onNodeWithTag("playback-description-close").assertDoesNotExist()
      runOnUiThread {
        onNode(hasContentDescription("Drag handle") and hasAnyAncestor(sheet)).performClick()
      }
      waitUntilDoesNotExist(matcher = sheet, timeoutMillis = 5_000)

      runOnUiThread { description.performClick() }
      runOnIdle { size.value = DesktopWindowSizes.tablet }
      val pane = hasTestTag("playback-description-pane")
      onNode(notes and hasAnyAncestor(pane)).assertIsDisplayed()
      runOnUiThread { onNodeWithTag("playback-description-close").performClick() }
      waitUntilDoesNotExist(matcher = pane, timeoutMillis = 5_000)
      description.assertIsFocused()
    }
  }

  @Test
  fun `scrolling past the first chapter in the sidebar keeps the player expanded`() {
    // A short, wide window makes the three preview chapters scroll in a side pane.
    uiTestRule.runRobotTest(windowSize = DpSize(width = 900.dp, height = 270.dp)) {
      openChapterPreview()
      openChapters()
      val list = onNodeWithTag("playback-chapters-list")
      val sheet = onNodeWithTag("playback-sheet")
      val top = sheet.fetchSemanticsNode().boundsInRoot.top
      val scroll = list.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
      list.performScrollToIndex(1)
      waitForIdle()
      assertThat(scroll.value()).isGreaterThan(0f)

      // Check during the gesture because the player can settle back into place afterwards.
      mainClock.autoAdvance = false
      try {
        runOnUiThread {
          list.performMouseInput {
            moveTo(center)
            scroll(delta = -10f)
          }
        }
        repeat(12) {
          mainClock.advanceTimeByFrame()
          assertThat(sheet.fetchSemanticsNode().boundsInRoot.top).isEqualTo(top)
        }
        assertThat(scroll.value()).isEqualTo(0f)
      } finally {
        mainClock.autoAdvance = true
      }
    }
  }

  @Test
  fun `compact play button fills its circular bounds at fractional density`() =
    DesktopUiTestRule(withEpisodes = true, pixelDensity = 2.625f).runPhoneRobotTest {
      // The bar clips the button through its real transition. Check all four circle edges.
      val pixels = onNodeWithTag("playback-bar-play-pause").captureToImage().toPixelMap()
      val diameterPx = 105 // 40 dp at 2.625 px per dp.
      assertThat(pixels.width).isEqualTo(diameterPx)
      assertThat(pixels.height).isEqualTo(diameterPx)
      val center = diameterPx / 2
      val background = pixels[0, 0]
      assertThat(pixels[0, center], name = "left edge").isNotEqualTo(background)
      assertThat(pixels[diameterPx - 1, center], name = "right edge").isNotEqualTo(background)
      assertThat(pixels[center, 0], name = "top edge").isNotEqualTo(background)
      assertThat(pixels[center, diameterPx - 1], name = "bottom edge").isNotEqualTo(background)
    }

  @Test
  fun `player controls share state across collapsed and expanded layouts`() {
    listOf(DesktopWindowSizes.phone, DesktopWindowSizes.tablet, DpSize(1440.dp, 900.dp)).forEach {
      size ->
      uiTestRule.runRobotTest(windowSize = size) {
        runOnUiThread { onNodeWithTag("playback-bar-play-pause").performTouchInput { click() } }
        onNodeWithTag("playback-bar-play-pause").assertContentDescriptionEquals("Play")
        onNodeWithTag("playback-screen").assertDoesNotExist()

        composeRobot<AppShellRobot> { openPlayback() }
        onNodeWithTag("playback-play-pause").assertContentDescriptionEquals("Play")
        onNodeWithTag("playback-seek").performSemanticsAction(SemanticsActions.SetProgress) {
          assertThat(it(1080f)).isTrue()
        }
        seePlayerText("18:00")

        runOnUiThread { onNodeWithTag("playback-back").performClick() }
        seePlayerText("17:45")
        runOnUiThread { onNodeWithTag("playback-forward").performClick() }
        seePlayerText("18:00")
        runOnUiThread {
          onNodeWithTag("playback-download")
            .assertContentDescriptionEquals("Download with Storymile Plus")
            .performClick()
        }
        val upsell = hasTestTag("download-upsell")
        waitUntilAtLeastOneExists(matcher = upsell, timeoutMillis = 5_000)
        onNodeWithTag("download-upsell-sign-in").assertIsDisplayed()
        runOnUiThread { onNodeWithTag("download-upsell-later").performScrollTo().performClick() }
        waitUntilDoesNotExist(matcher = upsell, timeoutMillis = 5_000)
        onNodeWithTag("playback-screen").assertIsDisplayed()
        onNodeWithTag("playback-play-pause").assertContentDescriptionEquals("Play")
        seePlayerText("18:00")

        composeRobot<AppShellRobot> { collapsePlayback() }
        onNodeWithTag("playback-bar-play-pause").assertContentDescriptionEquals("Play")
        composeRobot<AppShellRobot> { openPlayback() }
        seePlayerText("18:00")
      }
    }
  }

  @Test
  fun `changing the skip interval updates both directions in the bar and full player`() {
    uiTestRule.runRobotTest(windowSize = DesktopWindowSizes.desktop) {
      runOnUiThread { onNodeWithTag("tab-profile").performClick() }
      val row = hasTestTag("settings-skip-interval")
      val slider = onNodeWithContentDescription("Skip interval")
      val decrease = onNodeWithContentDescription("Decrease skip interval")
      val increase = onNodeWithContentDescription("Increase skip interval")

      fun awaitInterval(seconds: Int) {
        val label = "$seconds seconds"
        waitUntilAtLeastOneExists(
          matcher = hasText(label) and (row or hasAnyAncestor(row)),
          timeoutMillis = 5_000,
        )
        assertThat(slider.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
          .isEqualTo(label)
      }

      waitUntilAtLeastOneExists(matcher = row, timeoutMillis = 5_000)
      runOnUiThread { onNode(row).performClick() }
      awaitInterval(15)
      // Each interval gets one tick, even though the steps differ in seconds.
      slider.performTouchInput { click(percentOffset(x = 0.27f, y = 0.5f)) }
      awaitInterval(10)
      runOnUiThread { decrease.performClick() }
      awaitInterval(5)
      decrease.assertIsNotEnabled()
      slider.performTouchInput { click(percentOffset(x = 0.73f, y = 0.5f)) }
      awaitInterval(30)
      runOnUiThread { increase.performClick() }
      awaitInterval(60)
      increase.assertIsNotEnabled()

      val back = hasTestTag("playback-bar-back") and hasContentDescription("Back 60 seconds")
      waitUntilAtLeastOneExists(matcher = back, timeoutMillis = 5_000)
      onNodeWithTag("playback-bar-forward").assertContentDescriptionEquals("Forward 60 seconds")
      runOnUiThread { onNode(back).performClick() }
      composeRobot<AppShellRobot> { openPlayback() }
      seePlayerText("11:34")
      onNodeWithTag("playback-back").assertContentDescriptionEquals("Back 60 seconds")
      runOnUiThread {
        onNodeWithTag("playback-forward")
          .assertContentDescriptionEquals("Forward 60 seconds")
          .performClick()
      }
      seePlayerText("12:34")
    }
  }

  @Test
  fun `saving from the player and removing from episode details updates both screens`() {
    uiTestRule.runPhoneRobotTest {
      composeRobot<AppShellRobot> { openPlayback() }
      val bookmark = hasTestTag("playback-bookmark")
      waitUntilAtLeastOneExists(matcher = bookmark and isEnabled(), timeoutMillis = 5_000)
      onNode(bookmark).assertIsOff().assertContentDescriptionEquals("Save episode")
      runOnUiThread { onNode(bookmark).performClick() }
      waitUntilAtLeastOneExists(
        matcher = bookmark and hasContentDescription("Remove from saved episodes"),
        timeoutMillis = 5_000,
      )
      onNode(bookmark).assertIsOn()

      composeRobot<AppShellRobot> {
        collapsePlayback()
        selectTab(TabsPresenter.Tab.LIBRARY)
      }
      runOnUiThread { onNodeWithTag("library-tab-saved").performClick() }
      val row = hasTestTag("library-saved-episode-0") and hasText("The art of slowing down")
      waitUntilAtLeastOneExists(matcher = row, timeoutMillis = 5_000)
      runOnUiThread { onNode(row).performClick() }
      val remove =
        hasTestTag("episode-details-save") and hasContentDescription("Remove from saved episodes")
      waitUntilAtLeastOneExists(matcher = remove, timeoutMillis = 5_000)
      runOnUiThread { onNode(remove).performScrollTo().performClick() }

      composeRobot<AppShellRobot> { openPlayback() }
      waitUntilAtLeastOneExists(
        matcher = bookmark and hasContentDescription("Save episode"),
        timeoutMillis = 5_000,
      )
      onNode(bookmark).assertIsOff()
    }
  }

  @Test
  fun `a sleep timer survives closing the player and can switch to the end of the episode`() {
    uiTestRule.runPhoneRobotTest {
      composeRobot<AppShellRobot> { openPlayback() }
      val moon = onNodeWithTag("playback-sleep")
      val sheet = hasTestTag("playback-sleep-sheet")
      val preset = hasTestTag("playback-option-sleep-15")
      runOnUiThread { moon.performScrollTo().performClick() }
      runOnUiThread { onNode(preset).performClick() }
      waitUntilAtLeastOneExists(matcher = preset and isSelected(), timeoutMillis = 5_000)
      onNode(hasAnyAncestor(sheet) and SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss))
        .performSemanticsAction(SemanticsActions.Dismiss)
      waitUntilDoesNotExist(matcher = sheet, timeoutMillis = 5_000)

      composeRobot<AppShellRobot> {
        collapsePlayback()
        openPlayback()
      }
      runOnUiThread {
        moon.performScrollTo().assertContentDescriptionEquals("Sleep timer").performClick()
      }
      onNode(preset).assertIsSelected()
      val time = hasTestTag("playback-sleep-time")
      runOnUiThread { onNodeWithTag("playback-option-sleep-end").performClick() }
      waitUntilAtLeastOneExists(matcher = time and hasText("At end"), timeoutMillis = 5_000)
      runOnUiThread { onNodeWithTag("playback-sleep-cancel").performClick() }
      waitUntilAtLeastOneExists(matcher = time and hasText("Off"), timeoutMillis = 5_000)
    }
  }

  @Test
  fun `player options use the show's speed across episodes and can restore the profile default`() {
    listOf(DesktopWindowSizes.phone, DesktopWindowSizes.tablet, DpSize(1440.dp, 900.dp)).forEach {
      size ->
      uiTestRule.runRobotTest(windowSize = size, darkTheme = false) {
        setProfileSpeed(1.1f)
        composeRobot<AppShellRobot> { openPlayback() }
        runOnUiThread { onNodeWithTag("playback-speed").performScrollTo().performClick() }
        onNodeWithText("All episodes of The Quiet Current").assertIsDisplayed()
        val profileDefault = onNodeWithText("Use default speed")
        val slider = onNodeWithContentDescription("Playback speed")

        fun assertSliderSpeed(expected: Float) {
          val progress =
            slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
          assertThat(progress.current).isEqualTo(expected)
        }

        runOnUiThread { profileDefault.assertIsOff().performClick() }
        profileDefault.assertIsOn()
        assertSliderSpeed(1.1f)
        // The 1.1× tick is 40% of the way from 0.5× to 2.0×.
        slider.performTouchInput { click(percentOffset(x = 0.4f, y = 0.5f)) }
        profileDefault.assertIsOn()
        val sheet = hasTestTag("playback-speed-sheet")
        runOnUiThread { onNodeWithContentDescription("Increase playback speed").performClick() }
        profileDefault.assertIsOff()
        onNode(hasText("1.2×") and hasAnyAncestor(sheet)).assertIsDisplayed()
        runOnUiThread { profileDefault.performClick() }
        profileDefault.assertIsOn()
        assertSliderSpeed(1.1f)
        slider.performTouchInput { swipeRight(startX = centerX, endX = right) }
        profileDefault.assertIsOff()
        assertSliderSpeed(2.0f)
        if (size == DesktopWindowSizes.phone) {
          val handle = onNode(hasContentDescription("Drag handle") and hasAnyAncestor(sheet))
          handle.assertHasClickAction()
          runOnUiThread {
            handle.performMouseInput {
              moveTo(center)
              press()
            }
          }
          mainClock.advanceTimeBy(250)
          onNode(isRoot() and hasAnyDescendant(sheet))
            .captureToImage()
            .saveScreenshot("phone-playback-speed-sheet")
          runOnUiThread { handle.performMouseInput { release() } }
          waitUntilDoesNotExist(matcher = sheet, timeoutMillis = 5_000)
        } else {
          dismissSpeedSheet()
        }
        onNodeWithTag("playback-speed").assertTextContains("2.0×")

        runOnUiThread { onNodeWithTag("playback-chapters").performScrollTo().performClick() }
        onNodeWithText("This episode has no chapters.").assertIsDisplayed()
        onNodeWithTag("playback-chapters-list").assertDoesNotExist()

        runOnUiThread { onNodeWithTag("playback-queue").performClick() }
        val nextEpisode = "Making room for what matters"
        runOnUiThread { onNodeWithText(nextEpisode).performClick() }
        runOnUiThread { onNodeWithTag("playback-seek").performScrollTo() }
        // The queue sidebar also shows the selected episode title.
        waitUntilAtLeastOneExists(
          matcher = hasTestTag("playback-title-expanded") and hasText(nextEpisode),
          useUnmergedTree = true,
          timeoutMillis = 5_000,
        )
        seePlayerText("0:00")
        onNodeWithTag("playback-play-pause").assertContentDescriptionEquals("Pause")

        runOnUiThread {
          onNodeWithTag("playback-speed")
            .performScrollTo()
            .assertTextContains("2.0×")
            .performClick()
        }
        runOnUiThread { profileDefault.assertIsOff().performClick() }
        profileDefault.assertIsOn()
        assertSliderSpeed(1.1f)
        dismissSpeedSheet()
        composeRobot<AppShellRobot> { collapsePlayback() }
        onNodeWithTag("playback-bar-play-pause").assertContentDescriptionEquals("Pause")
        composeRobot<AppShellRobot> { openPlayback() }
        runOnUiThread { onNodeWithTag("playback-speed").performScrollTo() }
        onNodeWithTag("playback-speed").assertTextContains("1.1×")
      }
    }
  }

  private fun ComposeUiTest.openChapterPreview() {
    robot<PlayerRobot> { showChapterPreview() }
    composeRobot<AppShellRobot> { openPlayback() }
    waitUntilAtLeastOneExists(
      matcher = hasTestTag("playback-current-chapter"),
      timeoutMillis = 5_000,
    )
  }

  private fun ComposeUiTest.openChapters() {
    runOnUiThread { onNodeWithTag("playback-chapters").performScrollTo().performClick() }
    onNodeWithTag("playback-chapters-list").assertIsDisplayed()
  }

  private fun ComposeUiTest.seeCurrentChapter() {
    onNodeWithTag("playback-chapter-1")
      .assertIsDisplayed()
      .assertIsSelected()
      .assertTextContains("Finding a slower rhythm")
      .assertTextContains("12:34")
  }

  private fun ComposeUiTest.setProfileSpeed(speed: Float) {
    runOnUiThread { onNodeWithTag("tab-profile").performClick() }
    val row = hasTestTag("settings-default-speed")
    waitUntilAtLeastOneExists(matcher = row, timeoutMillis = 5_000)
    runOnUiThread { onNode(row).performClick() }
    onNodeWithContentDescription("Playback speed").performSemanticsAction(
      SemanticsActions.SetProgress,
    ) {
      val _ = it(speed)
    }
    waitUntilAtLeastOneExists(
      matcher = hasText(PlaybackSpeed.format(speed)) and (row or hasAnyAncestor(row)),
      timeoutMillis = 5_000,
    )
    runOnUiThread {
      onNode(hasContentDescription("Back") and hasAnyAncestor(hasTestTag("settings-screen")))
        .performClick()
    }
  }

  private fun ComposeUiTest.seePlayerText(text: String) {
    val node =
      onNode(
        hasText(text) and hasAnyAncestor(hasTestTag("playback-screen")),
        useUnmergedTree = true,
      )
    waitUntilCatching("player shows $text", timeout = 3.seconds) { node.assertExists() }
    runOnUiThread { node.performScrollTo() }
    node.assertIsDisplayed()
  }
}
