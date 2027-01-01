package software.ralf.storymile

import kotlin.time.Duration.Companion.seconds
import org.junit.Rule
import org.junit.Test
import software.ralf.app.platform.robot.composeRobot
import software.ralf.app.platform.robot.robot
import software.ralf.app.platform.robot.waitUntilCatching
import software.ralf.storymile.downloads.DownloadNotificationRobot
import software.ralf.storymile.mediacontrols.PlaybackNotificationRobot
import software.ralf.storymile.player.PlayerRobot
import software.ralf.storymile.tabs.TabsPresenter

class StorymileAndroidUiTest {
  @get:Rule val uiTestRule = AndroidUiTestRule()

  @Test
  fun shows_app_navigation_and_content() = uiTestRule.runRobotTest {
    waitUntilCatching("app navigation and content displayed", timeout = 5.seconds) {
      composeRobot<AppShellRobot> { seeAppLayers(playbackVisible = false) }
    }
  }

  @Test
  fun background_playback_controls_survive_pause_until_stop() = uiTestRule.runRobotTest {
    robot<PlayerRobot> { showPreview() }
    robot<PlaybackNotificationRobot> {
      waitUntilCatching("media notification shown", timeout = 5.seconds) { seePlaying() }
      uiTestRule.backgroundApp()
      pause()
      waitUntilCatching("paused notification retained", timeout = 5.seconds) { seePaused() }
      nextTrack()
      waitUntilCatching("next seeks forward from 12:34", timeout = 5.seconds) {
        seePosition(769_000)
      }
      previousTrack()
      waitUntilCatching("previous returns to 12:34", timeout = 5.seconds) { seePosition(754_000) }
      resume()
      waitUntilCatching("playback resumed", timeout = 5.seconds) { seePlaying() }
      stop()
      waitUntilCatching("media notification dismissed", timeout = 5.seconds) { seeDismissed() }
    }
  }

  @Test
  fun each_download_notification_tap_opens_downloads() = uiTestRule.runRobotTest {
    robot<PlayerRobot> { showPreview() }
    waitUntilCatching("playback available", timeout = 5.seconds) {
      composeRobot<AppShellRobot> { seeAppLayers() }
    }
    robot<DownloadNotificationRobot> {
      tap()
      composeRobot<AppShellRobot> {
        seeSelectedTab(TabsPresenter.Tab.DOWNLOADS)
        selectTab(TabsPresenter.Tab.LIBRARY)
        openPlayback()
      }
      waitUntilCatching("playback expanded", timeout = 5.seconds) {
        composeRobot<AppShellRobot> { seePlaybackScreen(phone = true) }
      }
      tap()
      composeRobot<AppShellRobot> { seeSelectedTab(TabsPresenter.Tab.DOWNLOADS) }
      uiTestRule.assertDeepLinkCleared()
    }
  }

  @Test
  fun playback_swipes_preserve_the_selected_tab() = uiTestRule.runRobotTest {
    robot<PlayerRobot> { showPreview() }
    waitUntilCatching("playback available", timeout = 5.seconds) {
      composeRobot<AppShellRobot> { seeAppLayers() }
    }
    composeRobot<AppShellRobot> {
      selectTab(TabsPresenter.Tab.LIBRARY)
      dragPlaybackUp()
    }
    waitUntilCatching("playback expanded", timeout = 5.seconds) {
      composeRobot<AppShellRobot> { seePlaybackScreen(phone = true) }
    }
    composeRobot<AppShellRobot> { dragPlaybackDown() }
    waitUntilCatching("selected tab restored", timeout = 5.seconds) {
      composeRobot<AppShellRobot> { seeSelectedTab(TabsPresenter.Tab.LIBRARY) }
    }
  }
}
