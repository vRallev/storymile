package software.ralf.storymile

import android.content.Intent
import android.provider.Settings.Global.ANIMATOR_DURATION_SCALE
import android.provider.Settings.Global.TRANSITION_ANIMATION_SCALE
import android.provider.Settings.Global.WINDOW_ANIMATION_SCALE
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.v2.AndroidComposeTestRule
import androidx.test.ext.junit.rules.ActivityScenarioRule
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
  private val activityRule =
    if (initialLink == null) {
      ActivityScenarioRule(MainActivity::class.java)
    } else {
      // Launch through onCreate so the test covers delivery before the first template.
      val context = InstrumentationRegistry.getInstrumentation().targetContext
      val intent =
        Intent(context, MainActivity::class.java)
          .setAction(DeepLinkActions.encode(initialLink))
          .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
      ActivityScenarioRule<MainActivity>(intent)
    }
  private val composeTestRule =
    AndroidComposeTestRule(
      activityRule = activityRule,
      activityProvider = { rule -> getActivity(rule) },
    )

  override fun apply(base: Statement, description: Description): Statement {
    val wrappedBase =
      object : Statement() {
        override fun evaluate() {
          setSystemAnimations(enabled = false)
          try {
            base.evaluate()
          } finally {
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
    activityRule.scenario.recreate()
  }

  /** Check the activity intent after the requested screen appears. */
  fun assertDeepLinkCleared() {
    activityRule.scenario.onActivity { assertThat(it.intent.action).isNull() }
  }

  private fun getActivity(rule: ActivityScenarioRule<MainActivity>): MainActivity {
    var activity: MainActivity? = null
    rule.scenario.onActivity { currentActivity -> activity = currentActivity }
    return checkNotNull(activity) { "Activity was not set in the ActivityScenarioRule." }
  }

  private fun destroyRootScope() {
    kmpApplication().destroy()
  }

  private fun kmpApplication(): KmpApplication =
    (InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        as KmpApplication.Provider)
      .kmpApplication

  private fun setSystemAnimations(enabled: Boolean) {
    val value = if (enabled) "1.0" else "0.0"
    InstrumentationRegistry.getInstrumentation().uiAutomation.run {
      executeShellCommand("settings put global $WINDOW_ANIMATION_SCALE $value")
      executeShellCommand("settings put global $TRANSITION_ANIMATION_SCALE $value")
      executeShellCommand("settings put global $ANIMATOR_DURATION_SCALE $value")
    }
  }
}
