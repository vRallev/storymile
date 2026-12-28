package software.ralf.storymile.tabs

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import software.ralf.app.platform.presenter.compose.saveable.rememberReturningSaveableStateHolder
import software.ralf.storymile.deeplinks.DeepLink
import software.ralf.storymile.downloads.DownloadsPresenter
import software.ralf.storymile.home.HomePresenter
import software.ralf.storymile.library.LibraryPresenter
import software.ralf.storymile.user.UserScope

@Inject
@ContributesBinding(UserScope::class)
class TabsPresenterImpl(
  private val homePresenter: () -> HomePresenter<*>,
  private val libraryPresenter: () -> LibraryPresenter<*>,
  private val downloadsPresenter: () -> DownloadsPresenter<*>,
) : TabsPresenter {
  @Composable
  override fun present(input: TabsPresenter.Input): TabsPresenter.Model {
    var selection by remember { mutableStateOf(TabsPresenter.Tab.HOME) }
    // Choose the requested child before creating a presenter, including on the first frame.
    val selectedTab =
      when (input.deepLink) {
        DeepLink.Downloads -> TabsPresenter.Tab.DOWNLOADS
        is DeepLink.Library -> TabsPresenter.Tab.LIBRARY
        null -> selection
      }
    val tabState = rememberReturningSaveableStateHolder()
    val content =
      tabState.SaveableStateProvider(selectedTab.name) {
        when (selectedTab) {
          TabsPresenter.Tab.HOME -> remember { homePresenter() }.present(Unit)
          TabsPresenter.Tab.LIBRARY ->
            remember { libraryPresenter() }
              .present(LibraryPresenter.Input(input.deepLink as? DeepLink.Library))
          TabsPresenter.Tab.DOWNLOADS -> {
            val downloads = remember { downloadsPresenter() }.present(Unit)
            if (input.deepLink == DeepLink.Downloads) {
              SideEffect { downloads.onDownloadsSelected() }
            }
            downloads
          }
        }
      }
    if (input.deepLink != null) {
      SideEffect { selection = selectedTab }
    }
    return TabsPresenter.Model(
      selectedTab = selectedTab,
      content = content,
      onSelectTab = { tab ->
        when (tab) {
          TabsPresenter.Tab.HOME -> (content as? HomePresenter.Model)?.onHomeSelected?.invoke()
          TabsPresenter.Tab.LIBRARY ->
            (content as? LibraryPresenter.Model)?.onLibrarySelected?.invoke()
          TabsPresenter.Tab.DOWNLOADS ->
            (content as? DownloadsPresenter.Model)?.onDownloadsSelected?.invoke()
        }
        selection = tab
      },
    )
  }
}
