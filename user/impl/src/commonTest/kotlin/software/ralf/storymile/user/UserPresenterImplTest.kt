package software.ralf.storymile.user

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withCompositionLocal
import app.cash.turbine.ReceiveTurbine
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isTrue
import kotlin.test.Test
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.compose.test
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.buildTestScope
import software.ralf.app.platform.scope.di.metro.addMetroDependencyGraph
import software.ralf.storymile.deeplinks.DeepLink
import software.ralf.storymile.discovery.DiscoveredPodcast
import software.ralf.storymile.overlay.OverlayPresenter
import software.ralf.storymile.playback.PlaybackPresenter
import software.ralf.storymile.player.EpisodeListPlayback
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.PodcastEnclosure
import software.ralf.storymile.podcast.PodcastEpisode
import software.ralf.storymile.podcast.PodcastFeed
import software.ralf.storymile.podcastshows.LocalOpenShow
import software.ralf.storymile.podcastshows.ShowPresenter
import software.ralf.storymile.podcastshows.ShowSource
import software.ralf.storymile.presenternavigation.DefaultBackstackModel
import software.ralf.storymile.settings.SettingsPresenter
import software.ralf.storymile.tabs.TabsPresenter
import software.ralf.storymile.templates.AppTemplate

class UserPresenterImplTest {
  @Test
  fun `a deep link dismisses the overlay without resetting playback`() = runTest {
    val scope = Scope.buildTestScope(this) { addMetroDependencyGraph(FakeGraph("user")) }
    val manager = FakeUserManager(FakeUserSession(scope = scope, storageId = "12345"))
    val presenter: UserPresenter<AppTemplate> = UserPresenterImpl(manager)
    val input = MutableStateFlow(UserPresenter.Input())

    presenter.test(this, input) {
      (awaitTemplate().expandedPlayback as PlaybackContent).onIncrement()
      (awaitTemplate().expandedPlayback as PlaybackContent).onOpenOverlay()
      assertThat(awaitTemplate().overlay).isEqualTo(Overlay)

      input.value = UserPresenter.Input(DeepLink.Settings)
      runCurrent()
      val template = expectMostRecentItem() as AppTemplate.AdaptiveTemplate
      assertThat(template.overlay).isNull()
      assertThat((template.content as DefaultBackstackModel).backstack.last()).isEqualTo(Settings)
      assertThat((template.expandedPlayback as PlaybackContent).count).isEqualTo(1)

      // Playback must receive the new action after the previous overlay leaves composition.
      (template.expandedPlayback as PlaybackContent).onOpenOverlay()
      assertThat(awaitTemplate().overlay).isEqualTo(Overlay)
    }
  }

  @Test
  fun `changing users resets the overlay and disposes the previous profile`() = runTest {
    val first = FakeGraph("first")
    val second = FakeGraph("second")
    val firstScope = Scope.buildTestScope(this) { addMetroDependencyGraph(first) }
    val secondScope = Scope.buildTestScope(this) { addMetroDependencyGraph(second) }
    val userManager = FakeUserManager(FakeUserSession(scope = firstScope, storageId = "12345"))
    val presenter: UserPresenter<AppTemplate> = UserPresenterImpl(userManager)

    presenter.test(this, UserPresenter.Input()) {
      var template = awaitTemplate()
      assertThat((template.content as DefaultBackstackModel).backstack)
        .isEqualTo(listOf(Content("first")))
      assertThat(first.tabsPresenter.isActive).isTrue()
      assertThat(first.playbackPresenter.isActive).isTrue()

      (template.tabs as TabsPresenter.Model).onSelectTab(TabsPresenter.Tab.DOWNLOADS)
      template = awaitTemplate()
      assertThat((template.tabs as TabsPresenter.Model).selectedTab)
        .isEqualTo(TabsPresenter.Tab.DOWNLOADS)

      (template.playback as PlaybackContent).onIncrement()
      template = awaitTemplate()
      assertThat((template.tabs as TabsPresenter.Model).selectedTab)
        .isEqualTo(TabsPresenter.Tab.DOWNLOADS)
      assertThat((template.expandedPlayback as PlaybackContent).count).isEqualTo(1)

      (template.tabs as TabsPresenter.Model).onSelectTab(TabsPresenter.Tab.LIBRARY)
      template = awaitTemplate()
      assertThat((template.playback as PlaybackContent).count).isEqualTo(1)

      checkNotNull((template.playback as PlaybackContent).onOpenSettings).invoke()
      template = awaitTemplate()
      val settingsBackstack = (template.content as DefaultBackstackModel).backstack
      assertThat(settingsBackstack.first()).isEqualTo(Content("first"))
      assertThat(settingsBackstack.last()).isEqualTo(Settings)

      (template.playback as PlaybackContent).onOpenOverlay()
      assertThat(awaitTemplate().overlay).isEqualTo(Overlay)

      userManager.switchUser(FakeUserSession(scope = secondScope, storageId = "12346"))
      template = awaitTemplate()
      assertThat(template.overlay).isNull()
      assertThat((template.content as DefaultBackstackModel).backstack)
        .isEqualTo(listOf(Content("second")))
      assertThat((template.tabs as TabsPresenter.Model).selectedTab)
        .isEqualTo(TabsPresenter.Tab.HOME)
      assertThat((template.playback as PlaybackContent).count).isEqualTo(0)
      assertThat((template.expandedPlayback as PlaybackContent).count).isEqualTo(0)
      assertThat(first.tabsPresenter.isActive).isFalse()
      assertThat(first.playbackPresenter.isActive).isFalse()
      assertThat(second.tabsPresenter.isActive).isTrue()
      assertThat(second.playbackPresenter.isActive).isTrue()
    }
  }

  @Test
  fun `a late lookup leaves one copy of the playing show and preserves a different show`() =
    runTest {
      val episode = playingEpisode()
      listOf(episode.feedUrl, "https://feeds.test/other").forEach { resolvedUrl ->
        val graph = FakeGraph("user")
        val results = graph.tabsPresenter.content
        val loading = Catalog(Show(feedUrl = null))
        graph.tabsPresenter.content = loading
        val scope = Scope.buildTestScope(this) { addMetroDependencyGraph(graph) }
        val manager = FakeUserManager(FakeUserSession(scope = scope, storageId = "12345"))
        val presenter: UserPresenter<AppTemplate> = UserPresenterImpl(manager)

        presenter.test(this, UserPresenter.Input()) {
          val player = awaitTemplate().expandedPlayback as PlaybackContent
          requireNotNull(player.onOpenShow)(episode)
          val pushed = (awaitTemplate().content as DefaultBackstackModel).backstack
          val direct = pushed.last() as ShowPresenter.Model
          assertThat(direct.feedUrl).isEqualTo(episode.feedUrl)
          assertThat(pushed).isEqualTo(listOf(loading, direct))

          val resolved = Catalog(Show(resolvedUrl) { graph.tabsPresenter.content = results })
          graph.tabsPresenter.content = resolved
          // The lookup and removal of a duplicate can produce separate models.
          runCurrent()
          val template = expectMostRecentItem() as AppTemplate.AdaptiveTemplate
          val stack = template.content as DefaultBackstackModel
          assertThat(stack.backstack.last()).isEqualTo(direct)
          stack.onBack()
          val previous = if (resolvedUrl == episode.feedUrl) results else resolved
          assertThat((awaitTemplate().content as DefaultBackstackModel).backstack)
            .isEqualTo(listOf(previous))
        }
      }
    }

  private fun playingEpisode(): EpisodeSnapshot =
    EpisodeSnapshot(
      feedUrl = "https://feeds.test/playing",
      podcastTitle = "Playing",
      artworkUrl = null,
      episode =
        PodcastEpisode(
          id = "1",
          title = "First episode",
          description = null,
          author = null,
          artworkUrl = null,
          publishedAt = null,
          duration = null,
          enclosure =
            PodcastEnclosure(url = "https://audio.test/1.mp3", type = null, length = null),
        ),
    )

  private suspend fun ReceiveTurbine<AppTemplate>.awaitTemplate(): AppTemplate.AdaptiveTemplate =
    awaitItem() as AppTemplate.AdaptiveTemplate

  private class FakeUserManager(initialSession: UserSession) : UserManager {
    override val userSession: StateFlow<UserSession>
      field = MutableStateFlow(initialSession)

    override val profileWipeState: StateFlow<UserManager.ProfileWipeState> =
      MutableStateFlow(UserManager.ProfileWipeState.IDLE)

    override fun signOutAndWipeStorage(storageId: String) = Unit

    fun switchUser(session: UserSession) {
      userSession.value = session
    }
  }

  private class FakeUserSession(override val scope: Scope, override val storageId: String) :
    UserSession {
    override val user: StateFlow<User>
      get() = error("The root presenter does not use account state.")

    override fun setSignedIn(signedIn: Boolean) = Unit

    override fun setSubscriptionTier(tier: SubscriptionTier) = Unit
  }

  private class FakeGraph(user: String) : UserPresenterImpl.Graph {
    override val tabsPresenter = FakeTabsPresenter(user)
    override val playbackPresenter = FakePlaybackPresenter()
    override val overlayPresenter =
      object : OverlayPresenter {
        @Composable
        override fun present(input: Unit): OverlayPresenter.Model {
          var open by remember { mutableStateOf(false) }
          return OverlayModel(content = if (open) Overlay else null, onOpen = { open = true })
        }
      }
    override val episodeListPlayback =
      object : EpisodeListPlayback {
        override fun progress(episode: EpisodeSnapshot) = error("The root does not render rows.")
      }
    override val showPresenterFactory = DirectShowFactory

    override val settingsPresenter =
      object : SettingsPresenter<Settings> {
        @Composable override fun present(input: Unit): Settings = Settings
      }
  }

  private data object Settings : BaseModel

  private data object Overlay : BaseModel

  private data class OverlayModel(override val content: BaseModel?, val onOpen: () -> Unit) :
    OverlayPresenter.Model {
    @Composable
    override fun <T> withActions(children: @Composable () -> T): T =
      withCompositionLocal(LocalOpenOverlay provides onOpen) { children() }

    companion object {
      val LocalOpenOverlay = compositionLocalOf<() -> Unit> { error("Missing overlay actions") }
    }
  }

  private data class Catalog(override val currentShow: Show) : ShowPresenter.Host

  private data class Show(
    override val feedUrl: String?,
    override val onBack: () -> Unit = {},
  ) : ShowPresenter.Model {
    override val onCloseEpisode: (() -> Unit)? = null
  }

  private object DirectShowFactory : ShowPresenter.Factory {
    override fun create(episode: EpisodeSnapshot): ShowPresenter =
      object : ShowPresenter {
        private val show = Show(episode.feedUrl)

        @Composable override fun present(input: Unit): ShowPresenter.Model = show
      }

    override fun create(
      podcast: DiscoveredPodcast,
      catalog: List<DiscoveredPodcast>,
      source: ShowSource.Discovery,
    ): ShowPresenter = error("Unexpected catalog navigation")

    override fun create(show: PodcastFeed): ShowPresenter = error("Unexpected saved show")
  }

  private class FakeTabsPresenter(user: String) : TabsPresenter {
    var content by mutableStateOf<BaseModel>(Content(user))
    var isActive = false
      private set

    @Composable
    override fun present(input: TabsPresenter.Input): TabsPresenter.Model {
      var selectedTab by remember { mutableStateOf(TabsPresenter.Tab.HOME) }
      DisposableEffect(Unit) {
        isActive = true
        onDispose { isActive = false }
      }
      return TabsPresenter.Model(selectedTab, content) { selectedTab = it }
    }
  }

  private class FakePlaybackPresenter : PlaybackPresenter {
    var isActive = false
      private set

    @Composable
    override fun present(input: Unit): PlaybackPresenter.Model {
      var count by remember { mutableIntStateOf(0) }
      DisposableEffect(Unit) {
        isActive = true
        onDispose { isActive = false }
      }
      val content =
        PlaybackContent(
          count = count,
          onOpenSettings = LocalOpenSettings.current,
          onOpenShow = LocalOpenShow.current,
          onOpenOverlay = OverlayModel.LocalOpenOverlay.current,
          onIncrement = { count++ },
        )
      return Model(content, content)
    }

    private data class Model(
      override val collapsed: BaseModel,
      override val expanded: BaseModel,
    ) : PlaybackPresenter.Model
  }

  private data class Content(val user: String) : BaseModel

  private data class PlaybackContent(
    val count: Int,
    val onOpenSettings: (() -> Unit)?,
    val onOpenShow: ((EpisodeSnapshot) -> Unit)?,
    val onOpenOverlay: () -> Unit,
    val onIncrement: () -> Unit,
  ) : BaseModel
}
