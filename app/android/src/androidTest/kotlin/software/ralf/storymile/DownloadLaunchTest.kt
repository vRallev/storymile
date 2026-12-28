package software.ralf.storymile

import org.junit.Rule
import org.junit.Test
import software.ralf.app.platform.robot.composeRobot
import software.ralf.storymile.deeplinks.DeepLink
import software.ralf.storymile.tabs.TabsPresenter

class DownloadLaunchTest {
  @get:Rule val uiTestRule = AndroidUiTestRule(initialLink = DeepLink.Downloads)

  @Test
  fun the_download_link_opens_once_across_recreation() = uiTestRule.runRobotTest {
    composeRobot<AppShellRobot> {
      seeSelectedTab(TabsPresenter.Tab.DOWNLOADS)
      uiTestRule.assertDeepLinkCleared()
      selectTab(TabsPresenter.Tab.LIBRARY)
    }
    uiTestRule.recreateActivity()
    composeRobot<AppShellRobot> { seeSelectedTab(TabsPresenter.Tab.LIBRARY) }
  }
}
