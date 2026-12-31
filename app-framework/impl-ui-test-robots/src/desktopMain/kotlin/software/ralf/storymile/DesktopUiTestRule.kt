package software.ralf.storymile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import dev.zacsweers.metro.createGraphFactory
import kotlin.math.roundToInt
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import software.ralf.app.platform.robot.internal.RobotInternals
import software.ralf.app.platform.robot.robot
import software.ralf.storymile.player.PlayerRobot
import software.ralf.storymile.theme.LocalDarkThemeOverride

/**
 * Desktop integration-test fixture that renders the production application at a controlled size.
 *
 * A fresh application, root scope, Metro graph, and Compose presenter stream are created for each
 * test and destroyed after the Compose test scene closes. Each test starts with an empty library.
 * [withEpisodes] enables the playback preview before running the test. [withQueuePlayback] enables
 * the production player in Real mode with the test catalog and feeds. [pixelDensity] controls the
 * number of pixels per dp without changing the layout size.
 */
class DesktopUiTestRule(
  private val withEpisodes: Boolean = false,
  private val withQueuePlayback: Boolean = false,
  private val pixelDensity: Float = 1f,
) {
  init {
    require(!withEpisodes || !withQueuePlayback)
  }

  /** Runs [block] in the phone preset, optionally overriding the system theme with [darkTheme]. */
  fun runPhoneRobotTest(darkTheme: Boolean? = null, block: ComposeUiTest.() -> Unit) {
    runRobotTest(windowSize = DesktopWindowSizes.phone, darkTheme = darkTheme, block = block)
  }

  /** Runs [block] in the tablet preset, optionally overriding the system theme with [darkTheme]. */
  fun runTabletRobotTest(darkTheme: Boolean? = null, block: ComposeUiTest.() -> Unit) {
    runRobotTest(windowSize = DesktopWindowSizes.tablet, darkTheme = darkTheme, block = block)
  }

  /**
   * Runs [block] at [windowSize], optionally overriding the system theme with [darkTheme].
   * [contentSize] changes the app's live bounds within the test surface. [fontScale] sets the text
   * scale.
   */
  fun runRobotTest(
    windowSize: DpSize,
    darkTheme: Boolean? = null,
    contentSize: State<DpSize>? = null,
    fontScale: Float = 1f,
    block: ComposeUiTest.() -> Unit,
  ) {
    runRobotTest(windowSize, mutableStateOf(darkTheme), contentSize, fontScale, block)
  }

  /**
   * Runs [block] at [windowSize] and reacts to changes in the app's [darkTheme] override.
   * [contentSize] changes the app's live bounds within the test surface. [fontScale] sets the text
   * scale.
   */
  fun runRobotTest(
    windowSize: DpSize,
    darkTheme: State<Boolean?>,
    contentSize: State<DpSize>? = null,
    fontScale: Float = 1f,
    block: ComposeUiTest.() -> Unit,
  ) {
    val desktopApp = DesktopApp {
      if (withQueuePlayback) {
        createGraphFactory<QueuePlaybackDesktopTestGraph.Factory>().create(it)
      } else {
        createGraphFactory<TestDesktopAppGraph.Factory>().create(it)
      }
    }
    RobotInternals.setRootScopeProvider(desktopApp)

    try {
      runBlocking {
        withTimeout(10_000) {
          desktopApp.awaitReady()
          TestQueue.clear(desktopApp.rootScope)
        }
      }
      runDesktopComposeUiTest(
        width = (windowSize.width.value * pixelDensity).roundToInt(),
        height = (windowSize.height.value * pixelDensity).roundToInt(),
      ) {
        if (withEpisodes) {
          robot<PlayerRobot> { showPreview() }
        }
        setContent {
          CompositionLocalProvider(
            LocalDarkThemeOverride provides darkTheme.value,
            LocalDensity provides Density(density = pixelDensity, fontScale = fontScale),
          ) {
            if (contentSize == null && pixelDensity == 1f) {
              desktopApp.renderTemplates()
            } else {
              val nativeWindow = LocalWindowInfo.current
              val density = LocalDensity.current
              val resizedWindow =
                remember(contentSize, nativeWindow, density) {
                  object : WindowInfo by nativeWindow {
                    override val containerDpSize: DpSize
                      get() = contentSize?.value ?: windowSize

                    override val containerSize: IntSize
                      get() =
                        with(density) {
                          IntSize(
                            containerDpSize.width.roundToPx(),
                            containerDpSize.height.roundToPx(),
                          )
                        }
                  }
                }
              CompositionLocalProvider(LocalWindowInfo provides resizedWindow) {
                Box(Modifier.fillMaxSize()) {
                  Box(Modifier.size(resizedWindow.containerDpSize)) { desktopApp.renderTemplates() }
                }
              }
            }
          }
        }
        if (withEpisodes) {
          waitUntil(timeoutMillis = 5_000) {
            onAllNodes(hasTestTag("playback")).fetchSemanticsNodes().isNotEmpty()
          }
        }
        block()
      }
    } finally {
      RobotInternals.setRootScopeProvider(null)
      desktopApp.destroy()
    }
  }
}
