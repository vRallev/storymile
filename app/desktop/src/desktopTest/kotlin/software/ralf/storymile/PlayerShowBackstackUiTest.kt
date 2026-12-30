package software.ralf.storymile

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import kotlin.test.Test
import software.ralf.app.platform.robot.composeRobot
import software.ralf.app.platform.robot.waitUntilCatching
import software.ralf.storymile.discovery.DiscoveryRobot
import software.ralf.storymile.discovery.ShowRobot
import software.ralf.storymile.tabs.TabsPresenter.Tab

class PlayerShowBackstackUiTest {
  private val uiTestRule = DesktopUiTestRule(withEpisodes = true)

  @Test
  fun `the player reveals the existing podcast and one Back restores search`() {
    listOf(false, true).forEach { openEpisode ->
      uiTestRule.runPhoneRobotTest {
        playRecommendation()
        composeRobot<DiscoveryRobot> {
          search("Quiet")
          openPodcast("quiet-current")
        }
        composeRobot<ShowRobot> { seeShow() }
        if (openEpisode) {
          openSecondEpisode("The Quiet Current")
        }

        openPlayingShow()
        composeRobot<ShowRobot> { back() }
        composeRobot<DiscoveryRobot> { seeQuery("Quiet") }
      }
    }
  }

  @Test
  fun `opening a different podcast from the player preserves the episode under it`() {
    uiTestRule.runPhoneRobotTest {
      playRecommendation()
      composeRobot<DiscoveryRobot> {
        search("Field")
        openPodcast("field-notes")
      }
      composeRobot<ShowRobot> { seeShow() }
      openSecondEpisode("Field Notes")

      openPlayingShow()
      runOnUiThread { onNodeWithTag("show-back").performClick() }
      seeSecondEpisode("Field Notes")
    }
  }

  @Test
  fun `the player pops Settings and episode details above a followed podcast`() {
    uiTestRule.runPhoneRobotTest {
      followPlayingShowInLibrary()
      val row = onNodeWithTag("library-show-https://feeds.test/quiet-current")
      waitUntilCatching("Followed podcast listed") { row.assertIsDisplayed() }
      runOnUiThread { row.performClick() }
      composeRobot<ShowRobot> { seeShow() }
      openSecondEpisode("The Quiet Current")
      runOnUiThread { onNodeWithTag("tab-profile").performClick() }
      waitUntilAtLeastOneExists(matcher = hasTestTag("settings-screen"), timeoutMillis = 5_000)

      openPlayingShow()
      runOnUiThread { onNodeWithTag("show-back").performClick() }
      waitUntilCatching("Back returned to Shows") {
        onNodeWithTag("library-tab-shows").assertIsSelected()
        row.assertIsDisplayed()
      }
    }
  }

  @Test
  fun `opening a podcast over History preserves the episode in the inactive Shows tab`() {
    uiTestRule.runTabletRobotTest {
      followPlayingShowInLibrary()
      // The wide layout selects the first followed podcast and keeps the Library tabs visible.
      composeRobot<ShowRobot> { seeShow() }
      openSecondEpisode("The Quiet Current")
      runOnUiThread { onNodeWithTag("library-tab-history").performClick() }
      onNodeWithTag("library-tab-history").assertIsSelected()

      openPlayingShow()
      runOnUiThread { onNodeWithTag("show-back").performClick() }
      waitUntilCatching("Back returned to History") {
        onNodeWithTag("library-tab-history").assertIsSelected()
      }
      runOnUiThread { onNodeWithTag("library-tab-shows").performClick() }
      seeSecondEpisode("The Quiet Current")
    }
  }

  private fun ComposeUiTest.followPlayingShowInLibrary() {
    playRecommendation()
    composeRobot<DiscoveryRobot> { openPodcast("quiet-current") }
    composeRobot<ShowRobot> { follow() }
    composeRobot<AppShellRobot> { selectTab(Tab.LIBRARY) }
    runOnUiThread { onNodeWithTag("library-tab-shows").performClick() }
  }

  private fun ComposeUiTest.playRecommendation() {
    composeRobot<DiscoveryRobot> {
      discover()
      seePodcast("quiet-current")
    }
    runOnUiThread {
      onNodeWithTag("discovery-list").performScrollToNode(hasTestTag("episode-play-0"))
      onNodeWithTag("episode-play-0").performClick()
    }
    waitUntilCatching("The recommended episode starts playing") {
      onNodeWithTag("playback-title-collapsed", useUnmergedTree = true)
        .assertTextEquals("The Quiet Current episode 1")
    }
  }

  private fun ComposeUiTest.openSecondEpisode(show: String) {
    runOnUiThread {
      onNodeWithTag("show-detail").performScrollToNode(hasTestTag("episode-1"))
      onNodeWithTag("episode-1").performClick()
    }
    seeSecondEpisode(show)
  }

  private fun ComposeUiTest.seeSecondEpisode(show: String) {
    waitUntilAtLeastOneExists(
      matcher = hasTestTag("episode-details-title") and hasText("$show episode 2"),
      timeoutMillis = 5_000,
    )
    waitForIdle()
  }

  private fun ComposeUiTest.openPlayingShow() {
    composeRobot<AppShellRobot> { openPlayback() }
    runOnUiThread { onNodeWithTag("playback-subtitle-expanded").performClick() }
    waitUntilDoesNotExist(matcher = hasTestTag("playback-screen"), timeoutMillis = 5_000)
    waitUntilDoesNotExist(matcher = hasTestTag("episode-details-screen"), timeoutMillis = 5_000)
    composeRobot<ShowRobot> { seeShow() }
    runOnUiThread { onNodeWithTag("show-detail").performScrollToNode(hasTestTag("show-title")) }
    onNodeWithTag("show-title").assertTextEquals("The Quiet Current")
  }
}
