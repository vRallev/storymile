package software.ralf.storymile.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.backstack.nav3.LocalBackstackScope
import software.ralf.app.platform.presenter.backstack.nav3.backstack
import software.ralf.app.platform.presenter.backstack.nav3.presenterBackstack
import software.ralf.app.platform.presenter.backstack.nav3.requireNotNull
import software.ralf.app.platform.presenter.compose.ComposePresenter
import software.ralf.storymile.deeplinks.DeepLink
import software.ralf.storymile.discovery.DiscoveryPresenter
import software.ralf.storymile.libraryhistory.LibraryHistoryPresenter
import software.ralf.storymile.libraryqueue.LibraryQueuePresenter
import software.ralf.storymile.librarysaved.LibrarySavedPresenter
import software.ralf.storymile.libraryshows.LibraryShowsPresenter
import software.ralf.storymile.podcastshows.ShowPresenter
import software.ralf.storymile.presenternavigation.DefaultBackstackModel
import software.ralf.storymile.user.LocalOpenSettings
import software.ralf.storymile.user.UserScope

@Inject
@ContributesBinding(UserScope::class, binding = binding<LibraryPresenter<*>>())
class LibraryPresenterImpl(
  private val discoveryPresenterFactory: DiscoveryPresenter.Factory,
  private val queuePresenter: LibraryQueuePresenter,
  private val showsPresenter: LibraryShowsPresenter,
  private val savedPresenter: LibrarySavedPresenter,
  private val historyPresenter: LibraryHistoryPresenter,
) : LibraryPresenter<LibraryPresenterImpl.BackstackModel> {
  @Composable
  override fun present(input: LibraryPresenter.Input): BackstackModel {
    var selectedTab by
      rememberSaveable(
        stateSaver = Saver(save = { tab: Tab -> tab.name }, restore = { Tab.valueOf(it) }),
      ) {
        mutableStateOf(Tab.QUEUE)
      }
    val contentPresenter = remember {
      ComposePresenter<Unit, Model> {
        val backstack = LocalBackstackScope.requireNotNull()
        Model(
          selectedTab = selectedTab,
          queue = queuePresenter.present(Unit),
          shows = showsPresenter.present(Unit),
          saved = savedPresenter.present(Unit),
          history = historyPresenter.present(Unit),
          onSelectTab = { selectedTab = it },
          onOpenSettings = LocalOpenSettings.current,
          onDiscoverPodcasts = { backstack.push(discoveryPresenterFactory.create()) },
        )
      }
    }
    return presenterBackstack(contentPresenter) { models ->
      val root = models.first() as Model
      val requestedTab =
        when (input.deepLink) {
          DeepLink.Library.Queue -> Tab.QUEUE
          DeepLink.Library.Shows -> Tab.SHOWS
          DeepLink.Library.Saved -> Tab.SAVED
          DeepLink.Library.History -> Tab.HISTORY
          null -> null
        }
      // A link takes precedence over restored state and discovery in the first model.
      val pages =
        if (requestedTab == null) models else listOf(root.copy(selectedTab = requestedTab))
      val model =
        BackstackModel(
          content = DefaultBackstackModel(backstack = pages, onBack = { pop() }),
          onLibrarySelected = {
            while (backstack.size > 1) {
              pop()
            }
            root.queue.onCloseEpisode()
            root.shows.onCloseShow()
            root.saved.onCloseEpisode()
            root.history.onCloseEpisode()
          },
        )
      if (requestedTab != null) {
        SideEffect {
          selectedTab = requestedTab
          model.onLibrarySelected()
        }
      }
      model
    }
  }

  enum class Tab {
    QUEUE,
    SHOWS,
    SAVED,
    HISTORY,
  }

  /** [content] supplies the delegated renderer's navigation state. */
  data class BackstackModel(
    val content: DefaultBackstackModel,
    override val onLibrarySelected: () -> Unit,
  ) : LibraryPresenter.Model, ShowPresenter.Host {
    override val currentShow: ShowPresenter.Model?
      get() =
        when (val top = content.backstack.last()) {
          is ShowPresenter.Model -> top
          is Model -> {
            if (top.selectedTab == Tab.SHOWS) {
              top.shows.selectedShow as? ShowPresenter.Model
            } else {
              null
            }
          }
          else -> null
        }
  }

  /**
   * Library defaults to Queue and retains the selected tab when leaving Library. Discovery opens in
   * the Library backstack.
   */
  data class Model(
    val selectedTab: Tab,
    val queue: LibraryQueuePresenter.Model,
    val shows: LibraryShowsPresenter.Model,
    val saved: LibrarySavedPresenter.Model,
    val history: LibraryHistoryPresenter.Model,
    val onSelectTab: (Tab) -> Unit,
    val onDiscoverPodcasts: () -> Unit,
    val onOpenSettings: (() -> Unit)? = null,
  ) : BaseModel
}
