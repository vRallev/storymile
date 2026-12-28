package software.ralf.storymile

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.cash.turbine.ReceiveTurbine
import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isGreaterThan
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.isTrue
import com.sun.net.httpserver.HttpServer
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.createGraphFactory
import java.net.InetSocketAddress
import java.net.URI
import kotlin.test.Test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import software.ralf.app.platform.presenter.compose.test
import software.ralf.app.platform.scope.RootScopeProvider
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.buildTestScope
import software.ralf.app.platform.scope.coroutine.coroutineScope
import software.ralf.app.platform.scope.di.metro.metroDependencyGraph
import software.ralf.storymile.approot.AppRootPresenter
import software.ralf.storymile.deeplinks.DeepLinkHandler
import software.ralf.storymile.downloads.DownloadGate
import software.ralf.storymile.downloads.DownloadRepository
import software.ralf.storymile.downloads.DownloadRepository.Status
import software.ralf.storymile.downloads.TestDownloadRepository
import software.ralf.storymile.downloads.delete
import software.ralf.storymile.player.Player
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.FakePodcasts
import software.ralf.storymile.podcast.PodcastEnclosure
import software.ralf.storymile.podcast.PodcastEpisode
import software.ralf.storymile.podcast.QueueRepository
import software.ralf.storymile.restart.ApplicationRestarter
import software.ralf.storymile.restart.DefaultApplicationRestarter
import software.ralf.storymile.restart.testing.FakeApplicationRestarter
import software.ralf.storymile.runtimemode.RuntimeMode
import software.ralf.storymile.runtimemode.RuntimeModeController
import software.ralf.storymile.runtimemode.TestRuntimeModeController
import software.ralf.storymile.storage.DefaultStorage
import software.ralf.storymile.storage.DesktopStoragePlatform
import software.ralf.storymile.storage.InMemoryStoragePlatform
import software.ralf.storymile.storage.Storage
import software.ralf.storymile.storage.StoragePlatform
import software.ralf.storymile.templates.AppTemplate
import software.ralf.storymile.user.SubscriptionTier
import software.ralf.storymile.user.UserScope

class RuntimeModeStorageTest {
  @Test
  fun `advance downloads require Plus in real and fake mode`() = runTest {
    val platform = InMemoryStoragePlatform()
    withApplication(platform) { graph, _ ->
      assertThat(graph.runtimeModeController.mode).isEqualTo(RuntimeMode.Real)
      graph.checkDownloadAccess()
      graph.runtimeModeController.switchMode(RuntimeMode.Fake)
    }

    withApplication(platform) { graph, _ ->
      assertThat(graph.runtimeModeController.mode).isEqualTo(RuntimeMode.Fake)
      graph.checkDownloadAccess()
    }
  }

  @Test
  fun `a Plus profile downloads the bundled recording in fake mode`() = runTest {
    val platform = InMemoryStoragePlatform()
    seedStorage(platform)

    withApplication(platform) { graph, _ ->
      val session = graph.userManager.userSession.value
      val profile = session.scope.metroDependencyGraph<UserStorageBindings>()
      session.setSignedIn(signedIn = true)
      session.user.first { !it.isGuest }
      session.setSubscriptionTier(SubscriptionTier.PLUS)
      profile.downloadGate.access.first { it == DownloadGate.Access.ENABLED }
      val episode = profile.queue.episodes.filterNotNull().first { it.isNotEmpty() }.first()
      val uri = checkNotNull(FakePodcasts.audioUri(episode.episode.enclosure.url))
      val recording = URI(uri).toURL().openStream().use { it.readBytes() }

      profile.downloads.download(episode)
      val result =
        profile.downloads.state.first { state ->
          state.failure != null ||
            state.downloads.any { it.status is Status.Complete || it.status is Status.Failed }
        }
      assertThat(result.failure).isNull()
      assertThat(result.downloads.single().status)
        .isEqualTo(Status.Complete(recording.size.toLong(), "audio/mpeg"))
      val file = profile.downloads.openAudio(episode.episodeKey)
      assertThat(file?.read(offset = 0, maxBytes = recording.size)).isNotNull().isEqualTo(recording)
    }
  }

  @Test
  fun `signing out keeps saved audio playable and deletable until the profile is wiped`() =
    runTest {
      withApplication(InMemoryStoragePlatform()) { graph, _ ->
        val manager = graph.userManager
        val session = manager.userSession.value
        val profile = session.scope.metroDependencyGraph<UserStorageBindings>()
        session.setSignedIn(signedIn = true)
        session.user.first { !it.isGuest }
        session.setSubscriptionTier(SubscriptionTier.PLUS)
        profile.downloadGate.access.first { it == DownloadGate.Access.ENABLED }
        val (deleted, retained) = profile.downloads.downloadPair()

        session.setSignedIn(signedIn = false)
        profile.downloadGate.access.first { it == DownloadGate.Access.LOCKED }
        val file = profile.downloads.openAudio(deleted.episode.episodeKey)
        assertThat(file?.byteCount).isEqualTo(3L)
        assertThat(file?.read(offset = 1, maxBytes = 2)).isNotNull().isEqualTo(byteArrayOf(2, 3))

        profile.downloads.delete(deleted.id)
        profile.downloads.state.first { it.downloads.size == 1 }
        assertThat(profile.downloads.openAudio(deleted.episode.episodeKey)).isNull()
        assertThat(profile.downloads.openAudio(retained.episode.episodeKey)).isNotNull()

        // Wiping requires a signed-in account. Sign back into the same local profile.
        session.setSignedIn(signedIn = true)
        session.user.first { !it.isGuest }
        manager.signOutAndWipeStorage(session.storageId)
        val guest = manager.userSession.first { it !== session }
        assertThat(guest.user.value.isGuest).isTrue()
        val fresh = guest.scope.metroDependencyGraph<UserStorageBindings>()
        val initial = fresh.downloads.state.first { !it.isLoading }
        assertThat(initial.failure).isNull()
        assertThat(initial.downloads).isEmpty()
        assertThat(fresh.downloads.openAudio(retained.episode.episodeKey)).isNull()
      }
    }

  @Test
  fun `real playback bar follows the library queue`() = runTest {
    withApplication(InMemoryStoragePlatform()) { graph, _ ->
      assertThat(graph.runtimeModeController.mode).isEqualTo(RuntimeMode.Real)
      val queue =
        graph.userManager.userSession.value.scope.metroDependencyGraph<UserStorageBindings>().queue
      val player = graph.player()
      val episode =
        EpisodeSnapshot(
          feedUrl = "https://feeds.test/show.xml",
          podcastTitle = "Queued show",
          artworkUrl = null,
          episode =
            PodcastEpisode(
              id = "episode-1",
              title = "Queued episode",
              description = null,
              author = null,
              artworkUrl = null,
              publishedAt = null,
              duration = null,
              enclosure =
                PodcastEnclosure(
                  url = "https://audio.test/episode-1.mp3",
                  type = "audio/mpeg",
                  length = null,
                ),
            ),
        )

      graph.appRootPresenter.test(this, DeepLinkHandler()) {
        val initial = awaitItem() as AppTemplate.AdaptiveTemplate
        assertThat(initial.permissions).isNotNull()
        assertThat(initial.playback).isNull()
        assertThat(initial.expandedPlayback).isNull()

        queue.save(episode)
        val queued = awaitPlayback(visible = true)
        assertThat(queued.permissions).isNotNull()
        assertThat(queued.expandedPlayback).isNotNull()
        val selected = player.state.value
        assertThat(selected.episode).isEqualTo(episode)
        assertThat(selected.isPlaying).isFalse()

        queue.remove(episode)
        val empty = awaitPlayback(visible = false)
        assertThat(empty.permissions).isNotNull()
        assertThat(empty.expandedPlayback).isNull()
        cancelAndIgnoreRemainingEvents()
      }
    }
  }

  @Test
  fun `fake demo queue is ordered editable and resets after restart`() = runTest {
    val platform = InMemoryStoragePlatform()
    seedStorage(platform)
    val demoIds = (1..11).map { "test-episode-$it" }

    withApplication(platform) { graph, _ ->
      val queue =
        graph.userManager.userSession.value.scope.metroDependencyGraph<UserStorageBindings>().queue
      val entries = queue.episodes.filterNotNull()
      val initial = entries.first { it.size >= demoIds.size }
      assertThat(initial.map { it.episode.id }).isEqualTo(demoIds)
      assertThat(initial.map { it.podcastTitle to it.episode.author }.distinct())
        .isEqualTo(
          listOf(
            "Small Science" to "Coral",
            "History on Foot" to "Daniel",
            "Design Notes" to "Karen",
          ),
        )
      for (entry in initial) {
        val uri = checkNotNull(FakePodcasts.audioUri(entry.episode.enclosure.url))
        val recording = URI(uri).toURL().openStream().use { it.readBytes() }
        assertThat(recording.size > 1024).isTrue()
      }

      val player = graph.player()
      val playback = player.state.first { it.queuedEpisodes.size == initial.size }
      assertThat(playback.episode).isEqualTo(initial.first())
      assertThat(playback.queuedEpisodes).isEqualTo(initial)
      assertThat(playback.isPlaying).isFalse()
      assertThat(playback.positionMillis).isEqualTo(0L)
      assertThat(playback.durationMillis).isGreaterThan(0L)
      assertThat(playback.speed).isEqualTo(1f)

      val first = initial.first()
      val last = initial.last()
      queue.move(episode = last, target = first)
      val reordered = entries.first { it.firstOrNull() == last }
      assertThat(reordered).isEqualTo(listOf(last) + initial.dropLast(1))
      assertThat(player.state.first { it.queuedEpisodes == reordered }.episode).isEqualTo(first)

      val undo = CompletableDeferred<() -> Unit>()
      queue.removeWithUndo(last) { undo.complete(it) }
      assertThat(entries.first { it.size == initial.lastIndex }).isEqualTo(initial.dropLast(1))
      player.state.first { it.episode == first }
      undo.await()()
      assertThat(entries.first { it.size == initial.size }).isEqualTo(reordered)

      queue.remove(last)
      entries.first { it.size == initial.lastIndex }
    }

    withApplication(platform) { graph, _ ->
      val queue =
        graph.userManager.userSession.value.scope.metroDependencyGraph<UserStorageBindings>().queue
      val seeded = queue.episodes.filterNotNull().first { it.size >= demoIds.size }
      assertThat(seeded.map { it.episode.id }).isEqualTo(demoIds)
      graph.runtimeModeController.switchMode(RuntimeMode.Real)
    }

    withApplication(platform) { graph, _ ->
      val queue =
        graph.userManager.userSession.value.scope.metroDependencyGraph<UserStorageBindings>().queue
      assertThat(queue.episodes.filterNotNull().first()).isEqualTo(emptyList())
    }
  }

  @Test
  fun `fake app and user storage start empty and reset after application recreation`() = runTest {
    val platform = InMemoryStoragePlatform()
    val realStorageId = seedStorage(platform)

    withApplication(platform) { graph, restarter ->
      assertThat(graph.runtimeModeController.mode).isEqualTo(RuntimeMode.Fake)
      graph.storage.assertData(null)
      graph.userStorage().assertData(null)

      graph.storage.writeData("fake app")
      graph.userStorage().writeData("fake guest")

      graph.storage.assertData("fake app")
      graph.userStorage().assertData("fake guest")
      assertThat(restarter.restartCount).isEqualTo(0)
    }

    withRawStorage(platform, "common") { it.assertData("saved app") }
    withRawStorage(platform, "user-$realStorageId") { it.assertData("saved guest") }

    withApplication(platform) { graph, restarter ->
      assertThat(graph.runtimeModeController.mode).isEqualTo(RuntimeMode.Fake)
      graph.storage.assertData(null)
      graph.userStorage().assertData(null)
      assertThat(restarter.restartCount).isEqualTo(0)
    }
  }

  @Test
  fun `switching to real preserves saved data and keeps fake storage until restart`() = runTest {
    val platform = InMemoryStoragePlatform()
    seedStorage(platform)

    withApplication(platform) { graph, restarter ->
      graph.runtimeModeController.switchMode(RuntimeMode.Real)

      assertThat(graph.runtimeModeController.mode).isEqualTo(RuntimeMode.Fake)
      assertThat(restarter.restartCount).isEqualTo(1)
      graph.storage.writeData("outgoing fake app")
      graph.userStorage().writeData("outgoing fake guest")
    }

    withApplication(platform) { graph, restarter ->
      assertThat(graph.runtimeModeController.mode).isEqualTo(RuntimeMode.Real)
      graph.storage.assertData("saved app")
      graph.userStorage().assertData("saved guest")
      graph.storage.writeData("updated app")
      graph.userStorage().writeData("updated guest")
      assertThat(restarter.restartCount).isEqualTo(0)
    }

    withApplication(platform) { graph, _ ->
      assertThat(graph.runtimeModeController.mode).isEqualTo(RuntimeMode.Real)
      graph.storage.assertData("updated app")
      graph.userStorage().assertData("updated guest")
    }
  }

  /** Stop the server before reading either episode to verify offline access. */
  private suspend fun DownloadRepository.downloadPair(): List<DownloadRepository.Download> {
    val audio = byteArrayOf(1, 2, 3)
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/") { request ->
      request.use {
        it.responseHeaders.add("Content-Type", "audio/mpeg")
        it.sendResponseHeaders(200, audio.size.toLong())
        it.responseBody.write(audio)
      }
    }
    server.start()
    try {
      for (sample in FakePodcasts.queue.take(2)) {
        val episode = sample.episode
        val url = "http://127.0.0.1:${server.address.port}/${episode.id}.mp3"
        download(sample.copy(episode = episode.copy(enclosure = episode.enclosure.copy(url = url))))
      }
      val result = state.first { current ->
        current.failure != null ||
          current.downloads.any { it.status is Status.Failed } ||
          (current.downloads.size == 2 && current.downloads.all { it.status is Status.Complete })
      }
      assertThat(result.failure).isNull()
      assertThat(result.downloads.map { it.status })
        .isEqualTo(List(2) { Status.Complete(3, "audio/mpeg") })
      return result.downloads
    } finally {
      server.stop(0)
    }
  }

  private suspend fun Graph.checkDownloadAccess() {
    val session = userManager.userSession.value
    val gate = session.scope.metroDependencyGraph<UserStorageBindings>().downloadGate
    assertThat(gate.access.value).isEqualTo(DownloadGate.Access.LOCKED)

    session.setSignedIn(signedIn = true)
    session.user.first { !it.isGuest }
    assertThat(gate.access.value).isEqualTo(DownloadGate.Access.LOCKED)

    session.setSubscriptionTier(SubscriptionTier.PLUS)
    session.user.first { it.subscriptionTier == SubscriptionTier.PLUS }
    assertThat(gate.access.value).isEqualTo(DownloadGate.Access.ENABLED)

    session.setSignedIn(signedIn = false)
    session.user.first { it.isGuest }
    assertThat(gate.access.value).isEqualTo(DownloadGate.Access.LOCKED)
  }

  private suspend fun seedStorage(platform: StoragePlatform): String =
    withApplication(platform) { graph, _ ->
      val userSession = graph.userManager.userSession.value
      val userStorage = userSession.scope.metroDependencyGraph<UserStorageBindings>().storage
      graph.storage.writeData("saved app")
      userStorage.writeData("saved guest")
      graph.runtimeModeController.switchMode(RuntimeMode.Fake)
      userSession.storageId
    }

  private suspend fun ReceiveTurbine<AppTemplate>.awaitPlayback(
    visible: Boolean,
  ): AppTemplate.AdaptiveTemplate {
    while (true) {
      val model = awaitItem() as AppTemplate.AdaptiveTemplate
      if ((model.playback != null) == visible) {
        return model
      }
    }
  }

  private suspend fun TestScope.withRawStorage(
    platform: StoragePlatform,
    namespace: String,
    block: suspend (Storage) -> Unit,
  ) {
    val scope = Scope.buildTestScope(this)
    val storage: Storage = DefaultStorage(namespace, scope.coroutineScope(), platform)
    try {
      block(storage)
    } finally {
      scope.destroy()
    }
  }

  private suspend fun <T> withApplication(
    platform: StoragePlatform,
    block: suspend (Graph, FakeApplicationRestarter) -> T,
  ): T {
    val restarter = FakeApplicationRestarter()
    val application = KmpApplication {
      createGraphFactory<Graph.Factory>().create(it, platform, restarter)
    }
    try {
      application.awaitReady()
      return block(application.rootScope.metroDependencyGraph<Graph>(), restarter)
    } finally {
      application.destroy()
    }
  }

  private fun Graph.userStorage(): Storage =
    userManager.userSession.value.scope.metroDependencyGraph<UserStorageBindings>().storage

  private fun Graph.player(): Player =
    userManager.userSession.value.scope.metroDependencyGraph<UserStorageBindings>().player

  private suspend fun Storage.writeData(value: String) {
    preferences("settings").edit { it[stringPreferencesKey("value")] = value }
    files.directory("nested").write("value", "$value-file".encodeToByteArray())
    cache.directory("nested").write("value", "$value-cache".encodeToByteArray())
  }

  private suspend fun Storage.assertData(value: String?) {
    assertThat(preferences("settings").data.first()[stringPreferencesKey("value")]).isEqualTo(value)
    assertThat(files.directory("nested").read("value")?.decodeToString())
      .isEqualTo(value?.let { "$it-file" })
    assertThat(cache.directory("nested").read("value")?.decodeToString())
      .isEqualTo(value?.let { "$it-cache" })
  }

  @DependencyGraph(
    AppScope::class,
    excludes =
      [
        DesktopStoragePlatform::class,
        TestStorageBindings::class,
        TestRuntimeModeController::class,
        TestPlayer::class,
        TestDownloadRepository::class,
        DefaultApplicationRestarter::class,
      ],
  )
  interface Graph : AppGraph {
    val runtimeModeController: RuntimeModeController

    val appRootPresenter: AppRootPresenter

    @DependencyGraph.Factory
    fun interface Factory {
      fun create(
        @Provides rootScopeProvider: RootScopeProvider,
        @Provides storagePlatform: StoragePlatform,
        @Provides restarter: ApplicationRestarter,
      ): Graph
    }
  }

  @ContributesTo(UserScope::class)
  interface UserStorageBindings {
    @ForScope(UserScope::class) val storage: Storage

    val player: Player

    val downloadGate: DownloadGate

    val downloads: DownloadRepository

    val queue: QueueRepository
  }
}
