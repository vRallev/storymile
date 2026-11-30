package software.ralf.storymile

import app.cash.turbine.ReceiveTurbine
import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.createGraphFactory
import java.nio.file.Files
import kotlin.test.Test
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import software.ralf.app.platform.presenter.backstack.nav3.FakePresenterBackstackScope
import software.ralf.app.platform.presenter.backstack.nav3.withPresenterBackstackScope
import software.ralf.app.platform.presenter.compose.test
import software.ralf.app.platform.scope.RootScopeProvider
import software.ralf.app.platform.scope.coroutine.CoroutineScopeScoped
import software.ralf.app.platform.scope.di.metro.metroDependencyGraph
import software.ralf.storymile.discovery.PodcastDiscoveryRepository
import software.ralf.storymile.episodedetails.EpisodeDetailsPresenter
import software.ralf.storymile.player.Player
import software.ralf.storymile.podcast.PodcastFeedRepository
import software.ralf.storymile.podcast.SavedShowRepository
import software.ralf.storymile.podcastshows.ShowContentPresenter
import software.ralf.storymile.podcastshows.ShowSelection
import software.ralf.storymile.podcastshows.ShowSource
import software.ralf.storymile.storage.DefaultStorage
import software.ralf.storymile.storage.OkioStoragePlatform
import software.ralf.storymile.storage.RuntimeModeStorageFactory
import software.ralf.storymile.storage.Storage
import software.ralf.storymile.user.UserScope

class FollowShowPersistenceTest {
  @Test
  fun `follow and unfollow survive application recreation in the guest database`() = runTest {
    val root = Files.createTempDirectory("storymile-follow").toString().toPath()
    val platform =
      object : OkioStoragePlatform(FileSystem.SYSTEM, Dispatchers.IO) {
        override fun rootDirectory(): Path = root

        override fun cacheDirectory(): Path = root / "cache"
      }
    val storageFactory =
      object : Storage.Factory {
        override fun create(
          namespace: String,
          coroutineScope: CoroutineScope,
          mustBePersistent: Boolean,
        ): Storage = DefaultStorage(namespace, coroutineScope, platform)
      }
    try {
      withApplication(storageFactory) { graph, user ->
        graph.showPresenter(user).test(this) {
          awaitModel { it.followEnabled }.onToggleFollow()
          awaitModel { it.followed && it.followEnabled }
          val saved = user.savedShows.shows.filterNotNull().first().single()
          assertThat(saved.title).isEqualTo("The Quiet Current")
          assertThat(saved.episodes.size).isEqualTo(3)
          cancelAndIgnoreRemainingEvents()
        }
      }
      withApplication(storageFactory) { graph, user ->
        graph.showPresenter(user).test(this) {
          awaitModel { it.followed && it.followEnabled }.onToggleFollow()
          awaitModel { !it.followed && it.followEnabled }
          assertThat(user.savedShows.shows.filterNotNull().first()).isEmpty()
          cancelAndIgnoreRemainingEvents()
        }
      }
      withApplication(storageFactory) { graph, user ->
        graph.showPresenter(user).test(this) {
          assertThat(awaitModel { it.followEnabled }.followed).isFalse()
          assertThat(user.savedShows.shows.filterNotNull().first()).isEmpty()
          cancelAndIgnoreRemainingEvents()
        }
      }
    } finally {
      FileSystem.SYSTEM.deleteRecursively(root)
    }
  }

  private suspend fun Graph.showPresenter(user: UserBindings) =
    ShowContentPresenter(
        catalog = catalog,
        feeds = feeds,
        episodeDetailsFactory = user.episodeDetailsFactory,
        player = user.player,
        savedShows = user.savedShows,
        selection =
          ShowSelection.Discovery(
            initialPodcast =
              (catalog.popular.first { it is PodcastDiscoveryRepository.State.Success }
                  as PodcastDiscoveryRepository.State.Success)
                .podcasts
                .first(),
            podcasts = emptyList(),
          ),
        source = ShowSource.Browse,
        onBack = {},
      )
      .withPresenterBackstackScope(FakePresenterBackstackScope())

  private suspend fun ReceiveTurbine<ShowContentPresenter.Model>.awaitModel(
    predicate: (ShowContentPresenter.Model) -> Boolean,
  ): ShowContentPresenter.Model {
    while (true) {
      val model = awaitItem()
      if (predicate(model)) {
        return model
      }
    }
  }

  private suspend fun withApplication(
    storageFactory: Storage.Factory,
    block: suspend (Graph, UserBindings) -> Unit,
  ) {
    val application = KmpApplication {
      createGraphFactory<Graph.Factory>().create(it, storageFactory)
    }
    application.awaitReady()
    val graph = application.rootScope.metroDependencyGraph<Graph>()
    val user = graph.userManager.userSession.value.scope.metroDependencyGraph<UserBindings>()
    try {
      block(graph, user)
    } finally {
      application.destroy()
      user.coroutineOwner.coroutineContext.job.join()
      graph.appScopeCoroutineScopeScoped.coroutineContext.job.join()
    }
  }

  @DependencyGraph(
    AppScope::class,
    excludes =
      [DefaultStorage.Factory::class, RuntimeModeStorageFactory::class, TestStorageBindings::class],
  )
  interface Graph : AppGraph {
    val catalog: PodcastDiscoveryRepository
    val feeds: PodcastFeedRepository

    @DependencyGraph.Factory
    fun interface Factory {
      fun create(
        @Provides rootScopeProvider: RootScopeProvider,
        @Provides storageFactory: Storage.Factory,
      ): Graph
    }
  }

  @ContributesTo(UserScope::class)
  interface UserBindings {
    val savedShows: SavedShowRepository
    val episodeDetailsFactory: EpisodeDetailsPresenter.Factory
    val player: Player
    @ForScope(UserScope::class) val coroutineOwner: CoroutineScopeScoped
  }
}
