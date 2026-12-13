package software.ralf.storymile

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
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
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds
import software.ralf.app.platform.robot.composeRobot
import software.ralf.app.platform.robot.robot
import software.ralf.app.platform.robot.waitUntilCatching
import software.ralf.storymile.player.PlaybackSpeed
import software.ralf.storymile.podcast.EpisodeChapter
import software.ralf.storymile.tabs.TabsPresenter

class PlayerControlsUiTest {
  private val uiTestRule = DesktopUiTestRule(withEpisodes = true)

  @Test
  fun `episode chapters show the current section and seek to the selected one`() {
    uiTestRule.runPhoneRobotTest(darkTheme = false) {
      robot<PlayerRobot> {
        showPreview(
          chapters =
            listOf(
              EpisodeChapter(title = "A quieter morning", start = 0.seconds),
              EpisodeChapter(title = "Finding time to pause", start = 485.seconds),
              EpisodeChapter(title = "A walk without a phone", start = 1125.seconds),
              EpisodeChapter(title = "Making the habit stick", start = 1860.seconds),
            ),
        )
      }
      composeRobot<AppShellRobot> { openPlayback() }
      seePlayerText("Finding time to pause")
      onNodeWithTag("app-shell").captureToImage().saveScreenshot("chapters-after")
      runOnUiThread { onNodeWithTag("playback-chapters").performClick() }
      val list = hasTestTag("playback-options")
      onNode(isRoot() and hasAnyDescendant(list)).captureToImage().saveScreenshot("chapters-list")
      runOnUiThread { onNodeWithTag("playback-option-chapter-2").performClick() }
      seePlayerText("A walk without a phone")
      seePlayerText("18:45")
    }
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
        onNodeWithTag("playback-download").assertIsNotEnabled()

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

        onNodeWithTag("playback-sleep").assertIsNotEnabled()
        onNodeWithTag("playback-chapters").assertIsNotEnabled()
        runOnUiThread { onNodeWithTag("playback-more").performClick() }
        onNode(hasText("Show notes for The art of slowing down.")).assertIsDisplayed()
        runOnUiThread { onNode(hasText("Close")).performClick() }

        runOnUiThread { onNodeWithTag("playback-queue").performClick() }
        val nextEpisode = "Making room for what matters"
        runOnUiThread { onNodeWithText(nextEpisode).performClick() }
        runOnUiThread { onNodeWithTag("playback-seek").performScrollTo() }
        seePlayerText(nextEpisode)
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

  private fun ComposeUiTest.setProfileSpeed(speed: Float) {
    runOnUiThread { onNodeWithTag("tab-profile").performClick() }
    val row = hasTestTag("settings-default-speed")
    waitUntilAtLeastOneExists(matcher = row, timeoutMillis = 5_000)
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
