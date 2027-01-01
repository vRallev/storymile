package software.ralf.storymile.user

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withCompositionLocal
import androidx.compose.runtime.withCompositionLocals
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.backstack.nav3.LocalBackstackScope
import software.ralf.app.platform.presenter.backstack.nav3.PresenterBackstackScope
import software.ralf.app.platform.presenter.backstack.nav3.backstack
import software.ralf.app.platform.presenter.backstack.nav3.presenterBackstack
import software.ralf.app.platform.presenter.backstack.nav3.requireNotNull
import software.ralf.app.platform.presenter.compose.ComposePresenter
import software.ralf.app.platform.scope.di.metro.metroDependencyGraph
import software.ralf.storymile.deeplinks.DeepLink
import software.ralf.storymile.downloads.DownloadUpsellPresenter
import software.ralf.storymile.downloads.LocalOpenDownloadUpsell
import software.ralf.storymile.episodedetails.LocalEpisodeListPlayback
import software.ralf.storymile.playback.PlaybackPresenter
import software.ralf.storymile.player.EpisodeListPlayback
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcastshows.LocalOpenShow
import software.ralf.storymile.podcastshows.ShowPresenter
import software.ralf.storymile.presenternavigation.DefaultBackstackModel
import software.ralf.storymile.settings.SettingsPresenter
import software.ralf.storymile.tabs.TabsPresenter
import software.ralf.storymile.templates.AppTemplate

@Inject
@ContributesBinding(AppScope::class, binding = binding<UserPresenter<*>>())
class UserPresenterImpl(private val userManager: UserManager) : UserPresenter<AppTemplate> {
  @Composable
  override fun present(input: UserPresenter.Input): AppTemplate {
    val userSession by userManager.userSession.collectAsState()
    val userScope = userSession.scope
    return key(userScope) {
      val graph = remember { userScope.metroDependencyGraph<Graph>() }
      val upsellPresenter = remember { graph.downloadUpsellPresenter }
      // A deep link must reveal its destination even when the offer is open.
      val upsell = key(input.deepLink) { upsellPresenter.present(Unit) }
      withCompositionLocals(
        LocalEpisodeListPlayback provides graph.episodeListPlayback,
        LocalOpenDownloadUpsell provides upsell.onRequest,
      ) {
        graph.presentProfile(input = input, overlay = upsell.overlay)
      }
    }
  }

  /** Supply the same profile to tab lists, playback and shows pushed above the tabs. */
  @Composable
  private fun Graph.presentProfile(input: UserPresenter.Input, overlay: BaseModel?): AppTemplate {
    val deepLink by rememberUpdatedState(input.deepLink)
    val openShows = remember { mutableMapOf<String, () -> Unit>() }
    val root = remember {
      ComposePresenter<Unit, AppTemplate.AdaptiveTemplate> {
        presentRoot(deepLink = deepLink, openShows = openShows)
      }
    }
    return presenterBackstack(root) { models ->
      val template = models.first() as AppTemplate.AdaptiveTemplate
      val screens = listOf(template.content) + models.drop(1)
      // A show can belong to the active tab or sit above it. The nearest match wins.
      SideEffect {
        openShows.clear()
        screens.forEachIndexed { index, screen ->
          val show =
            when (screen) {
              is ShowPresenter.Host -> screen.currentShow
              is ShowPresenter.Model -> screen
              else -> null
            }
          val url = show?.feedUrl ?: return@forEachIndexed
          val closeEpisode = show.onCloseEpisode
          // A catalog lookup can finish after Now Playing opens the same feed. Remove only
          // the covered show, so the visible list or episode stays in place.
          if (
            screen is ShowPresenter.Host &&
              closeEpisode == null &&
              (backstack.getOrNull(index + 1) as? ShowEntry)?.feedUrl == url
          ) {
            show.onBack()
            return@forEachIndexed
          }
          openShows[url] = {
            while (backstack.lastIndex > index) {
              pop()
            }
            closeEpisode?.invoke()
          }
        }
      }
      template.copy(
        content = DefaultBackstackModel(backstack = screens, onBack = { pop() }),
        // A content destination would stay hidden behind expanded playback.
        overlay = overlay,
      )
    }
  }

  @Composable
  private fun Graph.presentRoot(
    deepLink: DeepLink?,
    openShows: Map<String, () -> Unit>,
  ): AppTemplate.AdaptiveTemplate {
    val stack = LocalBackstackScope.requireNotNull()
    val openSettings = remember {
      {
        if (stack.backstack.last() !is SettingsPresenter<*>) {
          stack.push(settingsPresenter)
        }
      }
    }
    val openShow: (EpisodeSnapshot) -> Unit = remember {
      { episode ->
        val reveal = openShows[episode.feedUrl]
        if (reveal != null) {
          reveal()
        } else if ((stack.backstack.last() as? ShowEntry)?.feedUrl != episode.feedUrl) {
          // A second tap can arrive before the new show publishes its first model.
          stack.push(
            ShowEntry(
              feedUrl = episode.feedUrl,
              presenter = showPresenterFactory.create(episode),
              openSettings = openSettings,
            ),
          )
        }
      }
    }
    when (deepLink) {
      DeepLink.Settings -> SideEffect { openSettings() }
      is DeepLink.Tab -> SideEffect { stack.returnToTabs() }
      null -> Unit
    }
    return withCompositionLocals(
      LocalOpenSettings provides openSettings,
      LocalOpenShow provides openShow,
    ) {
      val tabs = remember { tabsPresenter }.present(TabsPresenter.Input(deepLink as? DeepLink.Tab))
      val playback = remember { playbackPresenter }.present(Unit)
      AppTemplate.AdaptiveTemplate(
        content = tabs.content,
        tabs =
          tabs.copy(
            onSelectTab = { tab ->
              stack.returnToTabs()
              tabs.onSelectTab(tab)
            },
          ),
        playback = playback.collapsed,
        expandedPlayback = playback.expanded,
      )
    }
  }

  /** A tab selection dismisses both the show and any settings opened above it. */
  private fun PresenterBackstackScope.returnToTabs() {
    while (backstack.size > 1) {
      pop()
    }
  }

  /** Shows opened above the tabs need the same profile action as the tab content. */
  private class ShowEntry(
    val feedUrl: String,
    private val presenter: ShowPresenter,
    private val openSettings: () -> Unit,
  ) : ComposePresenter<Unit, ShowPresenter.Model> {
    @Composable
    override fun present(input: Unit): ShowPresenter.Model =
      withCompositionLocal(LocalOpenSettings provides openSettings) { presenter.present(Unit) }
  }

  @ContributesTo(UserScope::class)
  interface Graph {
    val tabsPresenter: TabsPresenter

    val playbackPresenter: PlaybackPresenter

    val downloadUpsellPresenter: DownloadUpsellPresenter

    val episodeListPlayback: EpisodeListPlayback

    val showPresenterFactory: ShowPresenter.Factory

    val settingsPresenter: SettingsPresenter<*>
  }
}
