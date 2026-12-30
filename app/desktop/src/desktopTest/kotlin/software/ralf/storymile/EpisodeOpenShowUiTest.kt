package software.ralf.storymile

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import kotlin.test.Test
import software.ralf.app.platform.robot.composeRobot
import software.ralf.app.platform.robot.robot
import software.ralf.storymile.discovery.DiscoveryRobot
import software.ralf.storymile.discovery.ShowRobot
import software.ralf.storymile.downloads.DownloadsRobot
import software.ralf.storymile.tabs.TabsPresenter.Tab

class EpisodeOpenShowUiTest {
  @Test
  fun `a recommendation opens its unfollowed podcast and Back restores the original episode`() {
    listOf(DesktopWindowSizes.phone, DesktopWindowSizes.tablet).forEach { size ->
      DesktopUiTestRule().runRobotTest(windowSize = size) {
        composeRobot<DiscoveryRobot> {
          discover()
          seePodcast("quiet-current")
        }
        selectEpisode(list = "discovery-list", index = 0)
        seeEpisode("The Quiet Current episode 1")
        openShow()
        onNodeWithTag("show-title").assertTextEquals("The Quiet Current")
        onNodeWithTag("show-list").assertDoesNotExist()
        composeRobot<ShowRobot> { seeFollowing(false) }

        // The second episode belongs to the open show. Its title must close just that episode.
        selectEpisode(list = "show-detail", index = 1)
        seeEpisode("The Quiet Current episode 2")
        openShow()
        onNodeWithTag("episode-details-screen").assertDoesNotExist()
        runOnUiThread { onNodeWithTag("show-back").performClick() }
        seeEpisode("The Quiet Current episode 1")
        runOnUiThread { onNodeWithTag("episode-details-back").performClick() }
        waitUntilAtLeastOneExists(matcher = hasTestTag("discovery-screen"), timeoutMillis = 5_000)
        onNodeWithTag("episode-0").assertIsDisplayed()
      }
    }
  }

  @Test
  fun `a History preview survives a show visit and tab selection clears the show and Settings`() {
    DesktopUiTestRule().runTabletRobotTest {
      robot<ListeningHistoryRobot> { seed() }
      composeRobot<AppShellRobot> { selectTab(Tab.LIBRARY) }
      runOnUiThread { onNodeWithTag("library-tab-history").performClick() }
      seeEpisode("Signs at a Glance")
      openShow()
      runOnUiThread { onNodeWithTag("show-back").performClick() }
      seeEpisode("Signs at a Glance")
      onNodeWithTag("library-history-episode-0").assertIsSelected()

      openShow()
      runOnUiThread { onNodeWithTag("tab-profile").performClick() }
      waitUntilAtLeastOneExists(matcher = hasTestTag("settings-screen"), timeoutMillis = 5_000)
      composeRobot<AppShellRobot> { selectTab(Tab.HOME) }
    }
  }

  @Test
  fun `Back restores the selected download after opening its podcast`() {
    DesktopUiTestRule().runPhoneRobotTest {
      robot<DownloadsRobot> { addSamples(count = 1) }
      composeRobot<AppShellRobot> { selectTab(Tab.DOWNLOADS) }
      waitUntilAtLeastOneExists(matcher = hasTestTag("downloads-episode-0"), timeoutMillis = 5_000)
      runOnUiThread { onNodeWithTag("downloads-episode-0").performClick() }
      seeEpisode("Test episode 1")
      openShow()
      runOnUiThread { onNodeWithTag("show-back").performClick() }
      seeEpisode("Test episode 1")
    }
  }

  private fun ComposeUiTest.selectEpisode(list: String, index: Int) {
    runOnUiThread {
      onNodeWithTag(list).performScrollToNode(hasTestTag("episode-$index"))
      onNodeWithTag("episode-$index").performClick()
    }
  }

  private fun ComposeUiTest.seeEpisode(title: String) {
    waitUntilAtLeastOneExists(
      matcher = hasTestTag("episode-details-title") and hasText(title),
      timeoutMillis = 5_000,
    )
    waitForIdle()
  }

  private fun ComposeUiTest.openShow() {
    runOnUiThread {
      onNodeWithTag("episode-details-subtitle")
        .performScrollTo()
        .assertHasClickAction()
        .performClick()
    }
    composeRobot<ShowRobot> { seeShow() }
    waitForIdle()
  }
}
