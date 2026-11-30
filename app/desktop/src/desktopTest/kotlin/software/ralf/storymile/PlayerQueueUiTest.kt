package software.ralf.storymile

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import software.ralf.app.platform.robot.composeRobot
import software.ralf.app.platform.robot.robot
import software.ralf.storymile.tabs.TabsPresenter

class PlayerQueueUiTest {
  private val uiTestRule = DesktopUiTestRule(withQueuePlayback = true)

  @Test
  fun `dragging the current episode changes its saved position in the player and Library`() {
    uiTestRule.runPhoneRobotTest(darkTheme = false) {
      openSampleQueue()
      moveCurrentEpisodeDown()
      val sheet = hasTestTag("playback-queue-sheet")
      runOnUiThread { onNodeWithTag("playback-queue-close").performClick() }
      onNode(sheet).assertDoesNotExist()
      composeRobot<AppShellRobot> {
        collapsePlayback()
        selectTab(TabsPresenter.Tab.LIBRARY)
      }
      seeRow(tag = "library-queue-episode-0", title = "Signs at a Glance")
      seeRow(tag = "library-queue-episode-1", title = "Push or Pull")
      seeRow(tag = "library-queue-episode-2", title = "Why Keys Click")
      onNodeWithTag("playback-title-collapsed", useUnmergedTree = true)
        .assertTextEquals("Push or Pull")

      composeRobot<AppShellRobot> { openPlayback() }
      openQueue()
      seeRow(tag = "playback-option-episode-0", title = "Signs at a Glance")
      seeCurrentEpisode(index = 1, title = "Push or Pull")
      seeRow(tag = "playback-option-episode-2", title = "Why Keys Click")
      runOnUiThread { onNode(sheet).performMouseInput { moveTo(topCenter) } }
      onNode(isRoot() and hasAnyDescendant(sheet))
        .captureToImage()
        .saveScreenshot("player-queue-after-phone")
    }
  }

  @Test
  fun `dragging an episode through the sheet keeps it open`() {
    uiTestRule.runPhoneRobotTest {
      openSampleQueue(
        "A Chair That Stacks",
        "What a Transit Map Leaves Out",
        "Test episode 1",
        "Test episode 2",
        "Test episode 3",
      )
      val sheet = onNodeWithTag("playback-queue-sheet")
      // Start away from the top so the list can scroll back to its boundary during the drag.
      onNode(hasScrollAction() and hasAnyAncestor(hasTestTag("playback-queue-sheet")))
        .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 20f) }
      val handle = onNodeWithTag("playback-queue-reorder-0", useUnmergedTree = true)
      val third = onNodeWithTag("playback-queue-reorder-2", useUnmergedTree = true)
      val distance =
        third.fetchSemanticsNode().boundsInRoot.center.y -
          handle.fetchSemanticsNode().boundsInRoot.center.y
      mainClock.autoAdvance = false
      try {
        runOnUiThread {
          handle.performMouseInput {
            moveTo(center)
            press()
            moveBy(Offset(x = -4f, y = 2f))
          }
        }
        repeat(3) {
          runOnUiThread {
            sheet.performMouseInput {
              moveBy(Offset(x = 0f, y = distance * 0.37f))
              // Mouse drags can briefly move sideways between vertical steps.
              moveBy(Offset(x = -1f, y = 0f))
            }
          }
          mainClock.advanceTimeBy(50)
        }
        // A trackpad can scroll upward while the reorder handle is still held.
        runOnUiThread { sheet.performMouseInput { scroll(delta = -50f) } }
        mainClock.advanceTimeBy(350)
        runOnUiThread { sheet.performMouseInput { release() } }
      } finally {
        mainClock.autoAdvance = true
      }

      waitForIdle()
      sheet.assertIsDisplayed()
      seeRow(tag = "playback-option-episode-0", title = "Signs at a Glance")
      seeRow(tag = "playback-option-episode-1", title = "Why Keys Click")
      seeCurrentEpisode(index = 2, title = "Push or Pull")

      val grabber = onNodeWithContentDescription("Drag handle", useUnmergedTree = true)
      runOnUiThread {
        grabber.performMouseInput {
          moveTo(center)
          press()
          moveBy(Offset(x = 0f, y = distance * 2))
          release()
        }
      }
      waitUntilDoesNotExist(matcher = hasTestTag("playback-queue-sheet"), timeoutMillis = 5_000)
      onNodeWithTag("playback-screen").assertIsDisplayed()
    }
  }

  @Test
  fun `selecting an episode keeps the earlier and later rows in their saved order`() {
    DesktopUiTestRule(withEpisodes = true).runPhoneRobotTest {
      composeRobot<AppShellRobot> { openPlayback() }
      openQueue()
      val titles =
        listOf(
          "The art of slowing down",
          "The sound of a quieter life",
          "Making room for what matters",
          "Small moments, big meaning",
        )
      listOf(2, 0).forEach { selected ->
        runOnUiThread {
          onNode(hasTestTag("playback-option-episode-$selected") and hasText(titles[selected]))
            .performClick()
        }
        openQueue()
        seeCurrentEpisode(index = selected, title = titles[selected])
        titles.forEachIndexed { index, title ->
          seeRow(tag = "playback-option-episode-$index", title = title)
        }
      }
    }
  }

  @Test
  fun `queue stays open when the window changes between pane and sheet`() {
    val size = mutableStateOf(DesktopWindowSizes.desktop)
    uiTestRule.runRobotTest(windowSize = size.value, darkTheme = false, contentSize = size) {
      openSampleQueue()
      val pane = hasTestTag("playback-queue-pane")
      onNode(pane).assertIsDisplayed()
      moveCurrentEpisodeDown()
      onNodeWithTag("app-shell").captureToImage().saveScreenshot("player-queue-after-desktop")

      runOnIdle { size.value = DesktopWindowSizes.phone }
      onNodeWithTag("playback-queue-sheet").assertIsDisplayed()
      seeCurrentEpisode(index = 1, title = "Push or Pull")
      listOf(DpSize(width = 800.dp, height = 900.dp), DpSize(width = 840.dp, height = 400.dp))
        .forEach { next ->
          runOnIdle { size.value = next }
          onNode(pane).assertIsDisplayed()
          seeCurrentEpisode(index = 1, title = "Push or Pull")
        }
      runOnUiThread { onNodeWithTag("playback-screen").performKeyInput { pressKey(Key.Escape) } }
      waitUntilDoesNotExist(matcher = pane, timeoutMillis = 5_000)
      onNodeWithTag("playback-screen").assertIsDisplayed()
      runOnUiThread { onNodeWithTag("playback-screen").performKeyInput { pressKey(Key.Escape) } }
      waitUntilDoesNotExist(matcher = hasTestTag("playback-screen"), timeoutMillis = 5_000)
    }
  }

  private fun ComposeUiTest.openSampleQueue(vararg extraEpisodes: String) {
    robot<QueueRobot> {
      addSamples("Push or Pull", "Signs at a Glance", "Why Keys Click", *extraEpisodes)
    }
    waitUntilAtLeastOneExists(matcher = hasTestTag("playback"), timeoutMillis = 5_000)
    composeRobot<AppShellRobot> { openPlayback() }
    openQueue()
    seeCurrentEpisode(index = 0, title = "Push or Pull")
    seeRow(tag = "playback-option-episode-1", title = "Signs at a Glance")
    seeRow(tag = "playback-option-episode-2", title = "Why Keys Click")
  }

  private fun ComposeUiTest.moveCurrentEpisodeDown() {
    val first = onNodeWithTag("playback-queue-reorder-0", useUnmergedTree = true)
    val second = onNodeWithTag("playback-queue-reorder-1", useUnmergedTree = true)
    val offset =
      second.fetchSemanticsNode().boundsInRoot.center -
        first.fetchSemanticsNode().boundsInRoot.center
    runOnUiThread {
      first.performTouchInput { swipe(start = center, end = center + offset * 1.35f) }
    }
    seeRow(tag = "playback-option-episode-0", title = "Signs at a Glance")
    seeCurrentEpisode(index = 1, title = "Push or Pull")
    seeRow(tag = "playback-option-episode-2", title = "Why Keys Click")
  }

  private fun ComposeUiTest.openQueue() {
    runOnUiThread { onNodeWithTag("playback-queue").performScrollTo().performClick() }
  }

  private fun ComposeUiTest.seeCurrentEpisode(index: Int, title: String) {
    val tag = "playback-option-episode-$index"
    seeRow(tag = tag, title = title)
    onNodeWithTag(tag).assertIsSelected().assertTextContains("Now playing", substring = true)
    onNode(
        hasContentDescription("Reorder $title") and hasAnyAncestor(hasTestTag(tag)),
        useUnmergedTree = true,
      )
      .assertIsDisplayed()
  }

  private fun ComposeUiTest.seeRow(tag: String, title: String) {
    val row = hasTestTag(tag) and hasText(title)
    waitUntilAtLeastOneExists(matcher = row, timeoutMillis = 5_000)
    onNode(row).assertIsDisplayed()
  }
}
