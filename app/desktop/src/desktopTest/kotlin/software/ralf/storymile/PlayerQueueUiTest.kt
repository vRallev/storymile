package software.ralf.storymile

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import assertk.assertThat
import assertk.assertions.isCloseTo
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThan
import assertk.assertions.isLessThanOrEqualTo
import assertk.assertions.isStrictlyBetween
import assertk.assertions.isTrue
import kotlin.test.Test
import software.ralf.app.platform.robot.composeRobot
import software.ralf.app.platform.robot.robot
import software.ralf.storymile.player.PlayerRobot
import software.ralf.storymile.podcast.QueueRobot
import software.ralf.storymile.tabs.TabsPresenter

class PlayerQueueUiTest {
  private val uiTestRule = DesktopUiTestRule(withQueuePlayback = true)

  @Test
  fun `both queues keep the time left when playback pauses`() {
    DesktopUiTestRule().runPhoneRobotTest {
      val titles = arrayOf("Push or Pull", "Signs at a Glance")
      robot<QueueRobot> { addSamples(*titles) }
      robot<PlayerRobot> { showSampleQueue(*titles, playing = true) }
      val nowPlaying =
        SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Now playing")
      val progress = hasText("10 sec left")
      val dated = hasText("Sep 1, 2026")
      composeRobot<AppShellRobot> { selectTab(TabsPresenter.Tab.LIBRARY) }
      waitUntilAtLeastOneExists(
        matcher =
          hasTestTag("library-queue-episode-0") and
            dated and
            hasAnyDescendant(progress and nowPlaying),
        timeoutMillis = 5_000,
      )

      val cover =
        onNodeWithTag("library-queue-artwork-0", useUnmergedTree = true).getUnclippedBoundsInRoot()
      val bar =
        onNode(progress and hasAnyAncestor(hasTestTag("library-queue-episode-0")))
          .getUnclippedBoundsInRoot()
      // The title's line box includes blank space above the visible letters.
      val title = onNodeWithTag("library-queue-title-0", useUnmergedTree = true)
      val pixels = title.captureToImage().toPixelMap()
      val firstInk =
        (0 until pixels.height).first { y ->
          (0 until pixels.width).any { x -> pixels[x, y] != pixels[0, 0] }
        }
      val visibleTop = title.getUnclippedBoundsInRoot().top + with(density) { firstInk.toDp() }
      assertThat(visibleTop.value).isCloseTo(value = cover.top.value, delta = 1f)
      assertThat(bar.bottom).isEqualTo(cover.bottom)
      assertThat(bar.height).isEqualTo(14.dp)

      composeRobot<AppShellRobot> { openPlayback() }
      openQueue()
      val first = hasTestTag("playback-option-episode-0") and dated
      waitUntilAtLeastOneExists(
        matcher = first and hasAnyDescendant(progress and nowPlaying),
        timeoutMillis = 5_000,
      )
      robot<PlayerRobot> { showSampleQueue(*titles, playing = false) }
      waitUntilAtLeastOneExists(
        matcher = first and hasAnyDescendant(progress and !nowPlaying),
        timeoutMillis = 5_000,
      )
      onNode(first).assertIsSelected()
    }
  }

  @Test
  fun `the queue centers the artwork when the playing episode title wraps`() {
    checkTallQueueRow(title = "What a Transit Map Leaves Out", width = 390.dp, fontScale = 1f)
  }

  @Test
  fun `large text centers the artwork even with a single line title`() {
    checkTallQueueRow(title = "Push or Pull", width = 480.dp, fontScale = 2f)
  }

  private fun checkTallQueueRow(title: String, width: Dp, fontScale: Float) {
    DesktopUiTestRule().runRobotTest(
      windowSize = DpSize(width = width, height = 840.dp),
      fontScale = fontScale,
    ) {
      val titles = arrayOf(title, "Signs at a Glance")
      robot<QueueRobot> { addSamples(*titles) }
      robot<PlayerRobot> { showSampleQueue(*titles, playing = true) }
      composeRobot<AppShellRobot> { selectTab(TabsPresenter.Tab.LIBRARY) }
      val row = hasTestTag("library-queue-episode-0")
      val progress = hasText("10 sec left") and hasAnyAncestor(row)
      waitUntilAtLeastOneExists(matcher = progress, timeoutMillis = 5_000)
      val cover =
        onNodeWithTag("library-queue-artwork-0", useUnmergedTree = true).getUnclippedBoundsInRoot()
      val bounds = onNode(row).getUnclippedBoundsInRoot()
      assertThat((cover.top + cover.bottom).value)
        .isCloseTo(value = (bounds.top + bounds.bottom).value, delta = 1f)
      assertThat(onNode(progress).getUnclippedBoundsInRoot().bottom).isGreaterThan(cover.bottom)
    }
  }

  @Test
  fun `dragging the current episode changes its saved position in the player and Library`() {
    uiTestRule.runPhoneRobotTest(darkTheme = false) {
      openSampleQueue()
      moveCurrentEpisodeDown()
      val sheet = hasTestTag("playback-queue-sheet")
      onNodeWithTag("playback-queue-close").assertDoesNotExist()
      val grabber = queueSheetHandle()
      runOnUiThread { grabber.performKeyInput { pressKey(Key.Tab) } }
      runOnUiThread { grabber.performSemanticsAction(SemanticsActions.RequestFocus) }
      grabber.assertIsFocused()
      runOnUiThread { grabber.performKeyInput { pressKey(Key.Enter) } }
      waitUntilDoesNotExist(matcher = sheet, timeoutMillis = 5_000)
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
      val root = onNode(isRoot() and hasAnyDescendant(sheet))
      val windowBounds = root.getUnclippedBoundsInRoot()
      val lastRow = onNodeWithTag("playback-option-episode-2")
      assertThat(grabber.getUnclippedBoundsInRoot().top).isGreaterThan(windowBounds.top)
      assertThat(lastRow.getUnclippedBoundsInRoot().bottom).isLessThanOrEqualTo(windowBounds.bottom)
      // Sample the sheet surface between the handle and the top edge of its hit area.
      fun handleBackground() =
        grabber.captureToImage().toPixelMap().let { it[it.width / 2, it.height / 4] }

      val idleBackground = handleBackground()
      runOnUiThread { grabber.performMouseInput { moveTo(center) } }
      mainClock.advanceTimeBy(250)
      assertThat(handleBackground()).isEqualTo(idleBackground)
      runOnUiThread { grabber.performMouseInput { press() } }
      mainClock.advanceTimeBy(250)
      assertThat(handleBackground()).isEqualTo(idleBackground)
      root.captureToImage().saveScreenshot("player-queue-after-phone")
      runOnUiThread { grabber.performMouseInput { release() } }
      waitUntilDoesNotExist(matcher = sheet, timeoutMillis = 5_000)
    }
  }

  @Test
  fun `dragging an episode through the sheet keeps it open`() {
    uiTestRule.runPhoneRobotTest {
      openLongSampleQueue()
      val sheetTag = hasTestTag("playback-queue-sheet")
      val sheet = onNode(sheetTag)
      val grabber = queueSheetHandle()
      val list = onNode(hasScrollAction() and hasAnyAncestor(sheetTag))
      val originalHandleTop = grabber.fetchSemanticsNode().boundsInRoot.top
      runOnUiThread {
        list.performTouchInput {
          swipe(
            start = Offset(x = centerX, y = height * 0.1f),
            end = Offset(x = centerX, y = height * 0.9f),
          )
        }
      }
      assertThat(grabber.fetchSemanticsNode().boundsInRoot.top).isCloseTo(originalHandleTop, 1f)

      // Start away from the top so the list can scroll back to its boundary during the drag.
      list.performSemanticsAction(SemanticsActions.ScrollBy) { assertThat(it(0f, 20f)).isTrue() }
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
    }
  }

  @Test
  fun `long queue opens at full height and follows the handle down`() {
    uiTestRule.runPhoneRobotTest(darkTheme = false) {
      openLongSampleQueue()
      val sheetTag = hasTestTag("playback-queue-sheet")
      val grabber = queueSheetHandle()
      val root = onNode(isRoot() and hasAnyDescendant(sheetTag))
      val windowBounds = root.fetchSemanticsNode().boundsInRoot
      assertThat(grabber.fetchSemanticsNode().boundsInRoot.top).isCloseTo(windowBounds.top, 1f)
      seeRow(tag = "playback-option-episode-5", title = "Test episode 1")
      root.captureToImage().saveScreenshot("player-queue-expanded-phone")

      val list = onNode(hasScrollAction() and hasAnyAncestor(sheetTag))
      list.performScrollToIndex(7)
      seeRow(tag = "playback-option-episode-7", title = "Test episode 3")
      val startTop = grabber.fetchSemanticsNode().boundsInRoot.top
      assertThat(startTop).isCloseTo(windowBounds.top, 1f)

      val dragDistance = windowBounds.height * 0.7f
      runOnUiThread {
        grabber.performMouseInput {
          moveTo(center)
          press()
          moveBy(Offset(x = 0f, y = dragDistance))
        }
      }
      // Allow for the touch slop before the sheet starts tracking the pointer.
      assertThat(grabber.fetchSemanticsNode().boundsInRoot.top - startTop)
        .isCloseTo(dragDistance, 24f)
      runOnUiThread { grabber.performMouseInput { release() } }
      waitUntilDoesNotExist(matcher = sheetTag, timeoutMillis = 5_000)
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
        waitUntilDoesNotExist(matcher = hasTestTag("playback-queue-sheet"), timeoutMillis = 5_000)
        openQueue()
        seeCurrentEpisode(index = selected, title = titles[selected])
        titles.forEachIndexed { index, title ->
          seeRow(tag = "playback-option-episode-$index", title = title)
        }
      }
    }
  }

  @Test
  fun `queue slides into view and follows a player drag in both directions`() {
    DesktopUiTestRule(withEpisodes = true).runRobotTest(windowSize = DesktopWindowSizes.desktop) {
      val sheet = onNodeWithTag("playback-sheet")
      val collapsedTop = sheet.fetchSemanticsNode().boundsInRoot.top
      val pane = onNodeWithTag("playback-queue-pane")
      composeRobot<AppShellRobot> { openPlayback() }
      waitForIdle()
      mainClock.autoAdvance = false
      try {
        openQueue()
        mainClock.advanceTimeBy(208)
        val opening = pane.fetchSemanticsNode()
        val fullWidth = opening.layoutInfo.coordinates.size.width.toFloat()
        assertThat(opening.boundsInRoot.width).isStrictlyBetween(0f, fullWidth)
        mainClock.advanceTimeBy(500)
        assertThat(pane.fetchSemanticsNode().boundsInRoot.width).isEqualTo(fullWidth)

        runOnUiThread { onRoot().performTouchInput { down(Offset(x = 220f, y = 32f)) } }
        for (distance in listOf(0.7f, -0.4f)) {
          runOnUiThread {
            onRoot().performTouchInput { moveBy(Offset(x = 0f, y = collapsedTop * distance)) }
          }
          mainClock.advanceTimeByFrame()
          val expansion = 1f - sheet.fetchSemanticsNode().boundsInRoot.top / collapsedTop
          assertThat(expansion).isStrictlyBetween(0f, 1f)
          assertThat(pane.fetchSemanticsNode().boundsInRoot.width)
            .isCloseTo(fullWidth * expansion, 1f)
        }
        runOnUiThread {
          onRoot().performTouchInput {
            moveBy(Offset(x = 0f, y = collapsedTop))
            up()
          }
        }
      } finally {
        mainClock.autoAdvance = true
      }
      onNodeWithTag("playback-screen").assertDoesNotExist()
      composeRobot<AppShellRobot> { openPlayback() }
      onNodeWithTag("playback-screen").assertIsDisplayed()
      pane.assertDoesNotExist()
    }
  }

  @Test
  fun `queue stays open when the window changes between pane and sheet`() {
    val size = mutableStateOf(DesktopWindowSizes.desktop)
    uiTestRule.runRobotTest(windowSize = size.value, darkTheme = false, contentSize = size) {
      openSampleQueue()
      val pane = hasTestTag("playback-queue-pane")
      onNode(pane).assertIsDisplayed()
      onNodeWithTag("playback-queue-close").assertIsDisplayed()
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
      onNodeWithTag("playback-queue").assertIsFocused()
      onNodeWithTag("playback-screen").assertIsDisplayed()
      runOnUiThread { onNodeWithTag("playback-screen").performKeyInput { pressKey(Key.Escape) } }
      waitUntilDoesNotExist(matcher = hasTestTag("playback-screen"), timeoutMillis = 5_000)
    }
  }

  private fun ComposeUiTest.queueSheetHandle() =
    onNode(
      hasAnyAncestor(hasTestTag("playback-queue-sheet")) and
        hasContentDescription("Drag handle") and
        hasClickAction(),
    )

  private fun ComposeUiTest.openLongSampleQueue() {
    openSampleQueue(
      "A Chair That Stacks",
      "What a Transit Map Leaves Out",
      "Test episode 1",
      "Test episode 2",
      "Test episode 3",
    )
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
    onNodeWithTag(tag).assertIsSelected()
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
