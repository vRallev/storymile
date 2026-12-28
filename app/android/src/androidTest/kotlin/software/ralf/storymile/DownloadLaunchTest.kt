package software.ralf.storymile

import org.junit.Rule
import org.junit.Test
import software.ralf.app.platform.robot.composeRobot
import software.ralf.storymile.deeplinks.DeepLink
import software.ralf.storymile.tabs.TabsPresenter

class DownloadLaunchTest {
  @get:Rule val uiTestRule = AndroidUiTestRule(initialLink = DeepLink.Downloads)

  @Test
  fun launching_with_a_download_link_shows_the_list() = uiTestRule.runRobotTest {
    composeRobot<AppShellRobot> { seeSelectedTab(TabsPresenter.Tab.DOWNLOADS) }
  }
}
