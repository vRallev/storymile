package software.ralf.storymile

import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNull
import dev.zacsweers.metro.createGraphFactory
import kotlin.test.Test
import kotlinx.coroutines.test.runTest
import software.ralf.app.platform.presenter.backstack.nav3.PresenterBackstackModel
import software.ralf.app.platform.presenter.compose.composePresenterScope
import software.ralf.app.platform.scope.di.metro.metroDependencyGraph
import software.ralf.storymile.tabs.TabsPresenter
import software.ralf.storymile.templates.AppTemplate

class StorymileDesktopHeadlessTest {
  @Test
  fun `tab selection updates content without changing playback`() = runHeadlessTest {
    var tabs = awaitItem().assertDestination(TabsPresenter.Tab.HOME)
    listOf(TabsPresenter.Tab.DOWNLOADS, TabsPresenter.Tab.LIBRARY, TabsPresenter.Tab.HOME)
      .forEach { tab ->
        tabs.onSelectTab(tab)
        tabs = awaitItem().assertDestination(tab)
      }
  }

  private fun AppTemplate.assertDestination(expected: TabsPresenter.Tab): TabsPresenter.Model {
    assertThat(playback).isNull()
    assertThat(expandedPlayback).isNull()
    val navigation = tabs as TabsPresenter.Model
    assertThat(navigation.selectedTab).isEqualTo(expected)
    assertThat(content).isInstanceOf<PresenterBackstackModel>().given { shell ->
      assertThat(shell.backstack).containsExactly(navigation.content)
    }
    return navigation
  }

  /** Uses the production template stream with a test-owned presenter scope and an empty queue. */
  private fun runHeadlessTest(block: suspend ReceiveTurbine<AppTemplate>.() -> Unit) {
    runTest {
      val application = KmpApplication {
        createGraphFactory<TestDesktopAppGraph.Factory>().create(it)
      }
      try {
        application.awaitReady()
        TestQueue.clear(application.rootScope)
        val graph = application.rootScope.metroDependencyGraph<TemplateProvider.Graph>()
        val templateProvider = graph.templateProviderFactory.create(composePresenterScope())
        try {
          templateProvider.templates.test { block() }
        } finally {
          templateProvider.cancel()
        }
      } finally {
        application.destroy()
      }
    }
  }
}
