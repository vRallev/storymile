package software.ralf.storymile

import android.content.Intent
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import software.ralf.app.platform.robot.composeRobot
import software.ralf.storymile.deeplinks.DeepLink
import software.ralf.storymile.deeplinks.DeepLinkActions
import software.ralf.storymile.tabs.TabsPresenter

class StartupDeepLinkTest {
  // Register before launch so the tap arrives after onCreate and before the first draw.
  @get:Rule(order = 0)
  val startupTap =
    object : ExternalResource() {
      private val monitor = ActivityLifecycleMonitorRegistry.getInstance()
      private val callback = ActivityLifecycleCallback { activity, stage ->
        if (activity is MainActivity && stage == Stage.CREATED) {
          val instrumentation = InstrumentationRegistry.getInstrumentation()
          val tap = Intent(DeepLinkActions.encode(DeepLink.Downloads))
          instrumentation.callActivityOnNewIntent(activity, tap)
          instrumentation.callActivityOnNewIntent(activity, Intent(Intent.ACTION_MAIN))
        }
      }

      override fun before() = monitor.addLifecycleCallback(callback)

      override fun after() = monitor.removeLifecycleCallback(callback)
    }

  @get:Rule(order = 1) val uiTestRule = AndroidUiTestRule(initialLink = DeepLink.Library.History)

  @Test
  fun the_latest_deep_link_during_startup_wins() = uiTestRule.runRobotTest {
    composeRobot<AppShellRobot> { seeSelectedTab(TabsPresenter.Tab.DOWNLOADS) }
  }
}
