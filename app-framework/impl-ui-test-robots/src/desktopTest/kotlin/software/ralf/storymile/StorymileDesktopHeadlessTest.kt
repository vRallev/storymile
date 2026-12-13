package software.ralf.storymile

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNull
import kotlin.test.Test
import software.ralf.app.platform.presenter.backstack.nav3.PresenterBackstackModel
import software.ralf.storymile.tabs.TabsPresenter
import software.ralf.storymile.templates.AppTemplate

class StorymileDesktopHeadlessTest {
  private val headlessTestRule = DesktopHeadlessTestRule()

  @Test
  fun `tab selection updates content without changing playback`() = headlessTestRule.runPhoneTest {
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
}
