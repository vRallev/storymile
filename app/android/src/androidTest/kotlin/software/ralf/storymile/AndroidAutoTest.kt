package software.ralf.storymile

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import software.ralf.app.platform.robot.robot
import software.ralf.app.platform.robot.waitUntilCatching
import software.ralf.storymile.mediacontrols.MediaBrowserRobot
import software.ralf.storymile.mediacontrols.PlaybackNotificationRobot

class AndroidAutoTest {
  @Test
  fun browse_and_play_by_id_and_voice_without_opening_the_phone_app() {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val application = context.applicationContext as TestAndroidApplication
    // The car is the first client. Robot lookup needs the graph that this connection starts.
    val car = MediaBrowserRobot(application)
    try {
      car.connect()
      runBlocking { withTimeout(10_000) { TestQueue.awaitInitialQueue(application.rootScope) } }
      car.seeEpisode("Signs at a Glance")
      robot<PlaybackNotificationRobot> { seeDismissed() }

      // Enable the test player's transport simulation after checking that browsing stays silent.
      robot<PlayerRobot> { enablePlayback() }
      car.play("Signs at a Glance")
      waitUntilCatching("selected episode plays") { car.seePlaying("Signs at a Glance") }
      car.pause()
      waitUntilCatching("paused at start") { car.seePausedAt("Signs at a Glance", 0) }
      car.pressNext()
      waitUntilCatching("next seeks forward") { car.seePausedAt("Signs at a Glance", 15_000) }
      car.pressPrevious()
      waitUntilCatching("previous seeks back") { car.seePausedAt("Signs at a Glance", 0) }
      car.playFromSearch("Push or Pull")
      waitUntilCatching("voice request replaces the episode") { car.seePlaying("Push or Pull") }
      robot<PlaybackNotificationRobot> {
        waitUntilCatching("notification matches the session") { seePlaying() }
      }
      car.stop()
      robot<PlaybackNotificationRobot> {
        waitUntilCatching("stop dismisses the notification") { seeDismissed() }
      }
    } finally {
      car.close()
      application.kmpApplication.destroy()
    }
  }
}
