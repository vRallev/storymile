package software.ralf.storymile

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import kotlin.test.Test
import software.ralf.app.platform.robot.composeRobot
import software.ralf.app.platform.robot.robot
import software.ralf.storymile.tabs.TabsPresenter.Tab

class LibraryHistoryUiTest {
  private val uiTestRule = DesktopUiTestRule()

  @Test
  fun `phone history opens episode details and the remove button keeps the list open`() {
    uiTestRule.runPhoneRobotTest(darkTheme = false) {
      openHistory()
      runOnUiThread { onNodeWithTag("library-history-episode-2").performClick() }
      awaitDetail("Push or Pull")
      runOnUiThread { onNodeWithTag("episode-details-back").performClick() }
      awaitRow(index = 0, title = "Signs at a Glance")
      waitForIdle()
      onNodeWithTag("app-shell").captureToImage().saveScreenshot("library-history-phone-after")

      remove(index = 0, title = "Signs at a Glance")
      awaitRow(index = 0, title = "Test episode 4")
      onNodeWithTag("episode-details-screen").assertDoesNotExist()
      onNodeWithText("Today").assertDoesNotExist()
    }
  }

  @Test
  fun `tablet history replaces removed details and clears the pane when history is empty`() {
    uiTestRule.runTabletRobotTest(darkTheme = false) {
      openHistory()
      awaitDetail("Signs at a Glance")
      onNodeWithTag("app-shell").captureToImage().saveScreenshot("library-history-tablet-after")

      runOnUiThread { onNodeWithTag("library-history-episode-1").performClick() }
      awaitDetail("Test episode 4")
      remove(index = 1, title = "Test episode 4")
      awaitDetail("Signs at a Glance")
      onNodeWithTag("library-history-episode-0").assertIsSelected()
      awaitRow(index = 1, title = "Push or Pull")
      onNodeWithText("Yesterday").assertIsDisplayed()

      listOf("Signs at a Glance", "Push or Pull", "Test episode 1").forEach { title ->
        awaitRow(index = 0, title = title)
        remove(index = 0, title = title)
      }
      waitUntilAtLeastOneExists(
        matcher = hasText("No listening history yet"),
        timeoutMillis = 5_000,
      )
      onNodeWithText("No listening history yet").assertIsDisplayed()
      onNodeWithTag("episode-details-screen").assertDoesNotExist()
    }
  }

  private fun ComposeUiTest.openHistory() {
    robot<ListeningHistoryRobot> { seed() }
    composeRobot<AppShellRobot> { selectTab(Tab.LIBRARY) }
    runOnUiThread { onNodeWithTag("library-tab-history").performClick() }
    listOf("Signs at a Glance", "Test episode 4", "Push or Pull", "Test episode 1")
      .forEachIndexed { index, title -> awaitRow(index = index, title = title) }
    onNodeWithText("Today").assertIsDisplayed()
    onNodeWithText("Yesterday").assertIsDisplayed()
    waitForIdle()
  }

  private fun ComposeUiTest.awaitRow(index: Int, title: String) {
    waitUntilAtLeastOneExists(
      matcher = hasTestTag("library-history-episode-$index") and hasText(title),
      timeoutMillis = 5_000,
    )
  }

  private fun ComposeUiTest.awaitDetail(title: String) {
    waitUntilAtLeastOneExists(
      matcher = hasTestTag("episode-details-title") and hasText(title),
      timeoutMillis = 5_000,
    )
    onNodeWithTag("episode-details-title").assertIsDisplayed().assertTextEquals(title)
  }

  private fun ComposeUiTest.remove(index: Int, title: String) {
    val button = onNodeWithTag("library-history-remove-$index")
    button.assertContentDescriptionEquals("Remove $title from listening history")
    runOnUiThread { button.performTouchInput { click() } }
  }
}
