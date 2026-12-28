package software.ralf.storymile

import androidx.compose.ui.unit.DpSize
import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.createGraphFactory
import kotlinx.coroutines.test.runTest
import software.ralf.app.platform.presenter.compose.composePresenterScope
import software.ralf.app.platform.scope.di.metro.metroDependencyGraph
import software.ralf.storymile.deeplinks.DeepLink
import software.ralf.storymile.deeplinks.DeepLinkHandler
import software.ralf.storymile.screen.DefaultScreenSizeProvider
import software.ralf.storymile.screen.ScreenSize
import software.ralf.storymile.templates.AppTemplate

/**
 * Desktop integration-test fixture that observes production templates without rendering UI.
 *
 * Each test starts a fresh application, empty library, production-backed Metro graph, and root
 * presenter stream. The production window preset is reported directly to the screen-size provider
 * before the stream starts. A test-owned Compose presenter scope produces template emissions under
 * the test scheduler, allowing tests to exercise either adaptive presentation without a Compose
 * scene or polling.
 */
class DesktopHeadlessTestRule {
  /** Runs [block] against the templates produced for the production phone window preset. */
  fun runPhoneTest(
    initialLink: DeepLink? = null,
    block: suspend ReceiveTurbine<AppTemplate>.(DeepLinkHandler) -> Unit,
  ) {
    runHeadlessTest(windowSize = DesktopWindowSizes.phone, initialLink = initialLink, block = block)
  }

  /** Runs [block] against the templates produced for the production tablet window preset. */
  fun runTabletTest(
    initialLink: DeepLink? = null,
    block: suspend ReceiveTurbine<AppTemplate>.(DeepLinkHandler) -> Unit,
  ) {
    runHeadlessTest(
      windowSize = DesktopWindowSizes.tablet,
      initialLink = initialLink,
      block = block,
    )
  }

  private fun runHeadlessTest(
    windowSize: DpSize,
    initialLink: DeepLink?,
    block: suspend ReceiveTurbine<AppTemplate>.(DeepLinkHandler) -> Unit,
  ) {
    runTest {
      val application = KmpApplication {
        createGraphFactory<TestDesktopAppGraph.Factory>().create(it)
      }
      try {
        application.awaitReady()
        TestQueue.clear(application.rootScope)
        val graph = application.rootScope.metroDependencyGraph<Graph>()
        graph.screenSizeProvider.update(ScreenSize.from(windowSize.width, windowSize.height))
        // Exercise the same app-scoped binding as the root presenter, including on cold launch.
        val deepLinks = graph.deepLinks
        initialLink?.let(deepLinks::open)
        val templateProvider = graph.templateProviderFactory.create(composePresenterScope())
        try {
          templateProvider.templates.test { block(deepLinks) }
        } finally {
          templateProvider.cancel()
        }
      } finally {
        application.destroy()
      }
    }
  }

  /** Production dependencies needed to configure and observe the headless application. */
  @ContributesTo(AppScope::class)
  interface Graph : AppGraph {
    /** App-scoped provider that receives the controlled headless window dimensions. */
    val screenSizeProvider: DefaultScreenSizeProvider

    /** Factory for creating the production template provider with a deterministic test scope. */
    val templateProviderFactory: TemplateProvider.Factory
  }
}
