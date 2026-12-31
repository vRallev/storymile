package software.ralf.storymile

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import kotlin.test.Test
import software.ralf.app.platform.robot.composeRobot
import software.ralf.app.platform.robot.robot
import software.ralf.app.platform.robot.waitUntilCatching
import software.ralf.storymile.discovery.DiscoveryRobot
import software.ralf.storymile.discovery.ShowRobot
import software.ralf.storymile.player.PlayerRobot
import software.ralf.storymile.tabs.TabsPresenter.Tab

class PlayerOpenShowUiTest {
  @Test
  fun `Now playing opens the podcast over the current tab without interrupting playback`() {
    listOf(DesktopWindowSizes.phone, DesktopWindowSizes.desktop).forEach { size ->
      DesktopUiTestRule(withEpisodes = true).runRobotTest(windowSize = size) {
        composeRobot<DiscoveryRobot> {
          discover()
          seePodcast("quiet-current")
        }
        runOnUiThread {
          onNodeWithTag("discovery-list").performScrollToNode(hasTestTag("episode-play-0"))
          onNodeWithTag("episode-play-0").performClick()
        }
        val title = onNodeWithTag("playback-title-collapsed", useUnmergedTree = true)
        waitUntilCatching("The selected episode starts playing") {
          title.assertTextEquals("The Quiet Current episode 1")
        }
        composeRobot<AppShellRobot> { selectTab(Tab.DOWNLOADS) }

        // The mini-player subtitle must still expand the player.
        val subtitle = onNodeWithTag("playback-subtitle-collapsed", useUnmergedTree = true)
        runOnUiThread { subtitle.performTouchInput { click(center) } }
        runOnUiThread { onNodeWithTag("playback-forward").performClick() }
        val position = onNodeWithTag("playback-position-expanded", useUnmergedTree = true)
        waitUntilCatching("Playback advanced") { position.assertTextEquals("0:15") }
        val link = onNodeWithTag("playback-subtitle-expanded")
        link.assertTextEquals("The Quiet Current").assertHasClickAction()
        if (size == DesktopWindowSizes.phone) {
          runOnUiThread { link.performTouchInput { click(center) } }
        } else {
          runOnUiThread { link.performKeyInput { pressKey(Key.Tab) } }
          runOnUiThread { link.performSemanticsAction(SemanticsActions.RequestFocus) }
          runOnUiThread { link.performKeyInput { pressKey(Key.Enter) } }
        }

        waitUntilDoesNotExist(matcher = hasTestTag("playback-screen"), timeoutMillis = 5_000)
        composeRobot<ShowRobot> { seeShow() }
        onNodeWithTag("show-title").assertTextEquals("The Quiet Current")
        runOnUiThread {
          onNodeWithTag("show-detail").performScrollToNode(hasTestTag("episode-1"))
        }
        onNodeWithTag("episode-1")
          .assertIsDisplayed()
          .assertTextContains("The Quiet Current episode 2")
        title.assertTextEquals("The Quiet Current episode 1")
        onNodeWithTag("playback-bar-play-pause").assertContentDescriptionEquals("Pause")

        // Reopening the same podcast must reveal its list, even above another episode.
        runOnUiThread { onNodeWithTag("episode-1").performClick() }
        val details = hasTestTag("episode-details-screen")
        waitUntilAtLeastOneExists(matcher = details, timeoutMillis = 5_000)
        composeRobot<AppShellRobot> { openPlayback() }
        runOnUiThread { link.performClick() }
        waitUntilDoesNotExist(matcher = hasTestTag("playback-screen"), timeoutMillis = 5_000)
        waitUntilDoesNotExist(matcher = details, timeoutMillis = 5_000)
        composeRobot<ShowRobot> { seeShow() }
        runOnUiThread { onNodeWithTag("show-back").performClick() }
        composeRobot<AppShellRobot> {
          seeSelectedTab(Tab.DOWNLOADS)
          openPlayback()
        }
        position.assertTextEquals("0:15")
        robot<PlayerRobot> {
          seeCommands(toggles = 0, seeks = listOf(15_000L), speeds = emptyList())
        }
      }
    }
  }
}
