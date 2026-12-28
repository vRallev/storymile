package software.ralf.storymile

import app.cash.turbine.ReceiveTurbine
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import kotlin.test.Test
import software.ralf.app.platform.presenter.backstack.nav3.PresenterBackstackModel
import software.ralf.storymile.deeplinks.DeepLink
import software.ralf.storymile.deeplinks.DeepLinkHandler
import software.ralf.storymile.downloads.DownloadsPresenterImpl
import software.ralf.storymile.library.LibraryPresenterImpl
import software.ralf.storymile.settings.SettingsPresenterImpl
import software.ralf.storymile.tabs.TabsPresenter
import software.ralf.storymile.templates.AppTemplate

class StorymileDesktopHeadlessTest {
  private val deepLinks = DeepLinkHandler()
  private val headlessTestRule = DesktopHeadlessTestRule(deepLinks)

  @Test
  fun `a Downloads link opens the first screen and a second tap returns from Settings`() {
    deepLinks.open(DeepLink.Downloads)
    headlessTestRule.runPhoneTest {
      val first = awaitItem() as AppTemplate.AdaptiveTemplate
      val tabs = first.tabs as TabsPresenter.Model
      first.assertTabContent(tabs)
      assertThat(tabs.selectedTab).isEqualTo(TabsPresenter.Tab.DOWNLOADS)
      assertThat(tabs.content).isInstanceOf<DownloadsPresenterImpl.Model>()
      assertThat(deepLinks.pending.value).isNull()

      tabs.onSelectTab(TabsPresenter.Tab.LIBRARY)
      val library = awaitScreen<LibraryPresenterImpl.BackstackModel>().root()
      checkNotNull(library.onOpenSettings).invoke()
      awaitScreen<SettingsPresenterImpl.Model>()

      deepLinks.open(DeepLink.Downloads)
      awaitScreen<DownloadsPresenterImpl.Model>()
      assertThat(deepLinks.pending.value).isNull()
      cancelAndIgnoreRemainingEvents()
    }
  }

  @Test
  fun `a History link starts on the requested Library page and Settings returns to it`() {
    deepLinks.open(DeepLink.Library.History)
    headlessTestRule.runTabletTest {
      val first = awaitItem() as AppTemplate.AdaptiveTemplate
      val tabs = first.tabs as TabsPresenter.Model
      first.assertTabContent(tabs)
      assertThat(tabs.selectedTab).isEqualTo(TabsPresenter.Tab.LIBRARY)
      val library = tabs.content as LibraryPresenterImpl.BackstackModel
      assertThat(library.root().selectedTab).isEqualTo(LibraryPresenterImpl.Tab.HISTORY)

      deepLinks.open(DeepLink.Settings)
      awaitScreen<SettingsPresenterImpl.Model>().onBack()
      val restored = awaitScreen<LibraryPresenterImpl.BackstackModel>()
      assertThat(restored.root().selectedTab).isEqualTo(LibraryPresenterImpl.Tab.HISTORY)
      cancelAndIgnoreRemainingEvents()
    }
  }

  @Test
  fun `tab selection updates content without changing playback`() = headlessTestRule.runPhoneTest {
    assertThat(awaitItem()).isInstanceOf<AppTemplate.AdaptiveTemplate>().given { initial ->
      val playback = initial.playback
      val expandedPlayback = initial.expandedPlayback
      assertThat(playback).isNull()
      assertThat(expandedPlayback).isNull()
      assertThat(initial.tabs).isNotNull().isInstanceOf<TabsPresenter.Model>().given { initialTabs
        ->
        var tabs = initialTabs
        initial.assertTabContent(tabs)
        assertThat(tabs.selectedTab).isEqualTo(TabsPresenter.Tab.HOME)

        listOf(TabsPresenter.Tab.DOWNLOADS, TabsPresenter.Tab.LIBRARY, TabsPresenter.Tab.HOME)
          .forEach { tab ->
            tabs.onSelectTab(tab)
            assertThat(awaitItem()).isInstanceOf<AppTemplate.AdaptiveTemplate>().given { template ->
              assertThat(template.tabs).isNotNull().isInstanceOf<TabsPresenter.Model>().given {
                updatedTabs ->
                tabs = updatedTabs
                template.assertTabContent(tabs)
                assertThat(tabs.selectedTab).isEqualTo(tab)
              }
              assertThat(template.playback).isEqualTo(playback)
              assertThat(template.expandedPlayback).isEqualTo(expandedPlayback)
            }
          }
      }
    }
  }

  private fun AppTemplate.AdaptiveTemplate.assertTabContent(tabs: TabsPresenter.Model) {
    assertThat(content).isInstanceOf<PresenterBackstackModel>().given { shell ->
      assertThat(shell.backstack).containsExactly(tabs.content)
    }
  }

  /** Acknowledging a link can emit another model before the next screen opens. */
  private suspend inline fun <reified T> ReceiveTurbine<AppTemplate>.awaitScreen(): T {
    while (true) {
      val template = awaitItem() as AppTemplate.AdaptiveTemplate
      val top = (template.content as PresenterBackstackModel).backstack.last()
      if (top is T) {
        return top
      }
    }
  }

  private fun LibraryPresenterImpl.BackstackModel.root(): LibraryPresenterImpl.Model =
    content.backstack.single() as LibraryPresenterImpl.Model
}
