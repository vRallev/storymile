package software.ralf.storymile

import android.content.ComponentName
import android.content.Intent
import android.provider.Settings.Global.ANIMATOR_DURATION_SCALE
import android.provider.Settings.Global.TRANSITION_ANIMATION_SCALE
import android.provider.Settings.Global.WINDOW_ANIMATION_SCALE
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import assertk.assertThat
import assertk.assertions.isNull
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import software.ralf.storymile.deeplinks.DeepLink
import software.ralf.storymile.deeplinks.DeepLinkActions

/**
 * Android UI-test rule that launches the real activity with the integration-test Metro graph.
 *
 * The device determines the adaptive presentation. System animations are disabled for deterministic
 * assertions, while Compose animations remain available to the app.
 */
class AndroidUiTestRule(initialLink: DeepLink? = null) : TestRule {
  private val instrumentation = InstrumentationRegistry.getInstrumentation()
  private val composeTestRule = createEmptyComposeRule()
  private val launchIntent =
    Intent.makeMainActivity(ComponentName(instrumentation.targetContext, MainActivity::class.java))
      .apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        if (initialLink != null) {
          action = DeepLinkActions.encode(initialLink)
          addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
      }
  private lateinit var activity: MainActivity

  override fun apply(base: Statement, description: Description): Statement {
    val wrappedBase =
      object : Statement() {
        override fun evaluate() {
          // ActivityScenario ignores lifecycle events once MainActivity changes its intent.
          activity = instrumentation.startActivitySync(launchIntent) as MainActivity
          setSystemAnimations(enabled = false)
          try {
            base.evaluate()
          } finally {
            instrumentation.runOnMainSync { activity.finish() }
            instrumentation.waitForIdleSync()
            destroyRootScope()
            setSystemAnimations(enabled = true)
          }
        }
      }

    return composeTestRule.apply(wrappedBase, description)
  }

  /** Clears the library and runs [block] after the activity reaches an idle Compose state. */
  fun runRobotTest(block: ComposeTestRule.() -> Unit) {
    val kmpApplication = kmpApplication()
    runBlocking {
      withTimeout(10_000) {
        kmpApplication.awaitReady()
        TestQueue.clear(kmpApplication.rootScope)
      }
    }
    composeTestRule.waitForIdle()
    composeTestRule.block()
  }

  /** Recreate the activity while retaining its ViewModel. */
  fun recreateActivity() {
    val monitor = instrumentation.addMonitor(MainActivity::class.java.name, null, false)
    instrumentation.runOnMainSync { activity.recreate() }
    activity =
      checkNotNull(instrumentation.waitForMonitorWithTimeout(monitor, 10_000)) as MainActivity
    instrumentation.waitForIdleSync()
  }

  /** Leave the task alive so the media service can keep playing without a visible activity. */
  fun backgroundApp() {
    instrumentation.runOnMainSync { check(activity.moveTaskToBack(true)) }
    instrumentation.waitForIdleSync()
  }

  /** Check the activity intent after the requested screen appears. */
  fun assertDeepLinkCleared() {
    assertThat(composeTestRule.runOnUiThread { activity.intent.action }).isNull()
  }

  private fun destroyRootScope() {
    kmpApplication().destroy()
  }

  private fun kmpApplication(): KmpApplication =
    (instrumentation.targetContext.applicationContext as KmpApplication.Provider).kmpApplication

  private fun setSystemAnimations(enabled: Boolean) {
    val value = if (enabled) "1.0" else "0.0"
    instrumentation.uiAutomation.run {
      executeShellCommand("settings put global $WINDOW_ANIMATION_SCALE $value")
      executeShellCommand("settings put global $TRANSITION_ANIMATION_SCALE $value")
      executeShellCommand("settings put global $ANIMATOR_DURATION_SCALE $value")
    }
  }
}
