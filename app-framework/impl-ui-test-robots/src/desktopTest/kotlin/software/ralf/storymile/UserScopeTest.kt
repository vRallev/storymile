package software.ralf.storymile

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotEqualTo
import assertk.assertions.isNotNull
import assertk.assertions.isNotSameInstanceAs
import assertk.assertions.isNull
import assertk.assertions.isSameInstanceAs
import assertk.assertions.isTrue
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.createGraphFactory
import java.nio.file.Files
import kotlin.test.Test
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import software.ralf.app.platform.scope.RootScopeProvider
import software.ralf.app.platform.scope.coroutine.launch
import software.ralf.app.platform.scope.di.metro.metroDependencyGraph
import software.ralf.storymile.podcast.FakePodcasts
import software.ralf.storymile.podcast.QueueRepository
import software.ralf.storymile.storage.DefaultStorage
import software.ralf.storymile.storage.InMemoryStorageFactory
import software.ralf.storymile.storage.OkioStoragePlatform
import software.ralf.storymile.storage.RuntimeModeStorageFactory
import software.ralf.storymile.storage.Storage
import software.ralf.storymile.user.SubscriptionTier
import software.ralf.storymile.user.User
import software.ralf.storymile.user.UserManager
import software.ralf.storymile.user.UserScope
import software.ralf.storymile.user.UserSessionState

class UserScopeTest {
  @Test
  fun `application starts with a guest bound to its user scope`() = runTest {
    val application = KmpApplication {
      val graph = createGraphFactory<Graph.Factory>().create(it, InMemoryStorageFactory())
      assertThat(graph.userManager.state.value).isEqualTo(UserSessionState.Starting)
      graph
    }
    try {
      application.awaitReady()
      val manager: UserManager = application.rootScope.metroDependencyGraph<Graph>().userManager
      val userScope = manager.activeSession.scope
      val user: User = userScope.metroDependencyGraph<UserBindings>().user
      assertThat(user.isGuest).isTrue()
      assertThat(user.subscriptionTier).isEqualTo(SubscriptionTier.BASIC)
      assertThat(manager.activeSession.scope).isSameInstanceAs(userScope)
      assertThat(userScope.isDestroyed()).isFalse()
    } finally {
      application.destroy()
    }
  }

  @Test
  fun `each application owns a separate guest and scope`() = runTest {
    withApplication { firstGraph ->
      val firstManager: UserManager = firstGraph.userManager
      val firstScope = firstManager.activeSession.scope
      val first: User = firstScope.metroDependencyGraph<UserBindings>().user
      val second = withApplication { secondGraph ->
        val secondManager: UserManager = secondGraph.userManager
        val second: User =
          secondManager.activeSession.scope.metroDependencyGraph<UserBindings>().user
        assertThat(second.storageId).isNotEqualTo(first.storageId)
        assertThat(secondManager.activeSession.scope).isNotSameInstanceAs(firstScope)
        assertThat(firstManager.activeSession.scope).isSameInstanceAs(firstScope)
        secondManager
      }

      assertThat(second.state.value).isEqualTo(UserSessionState.Starting)
      assertThat(firstManager.activeSession.scope).isSameInstanceAs(firstScope)
      assertThat(firstScope.isDestroyed()).isFalse()
      val storage: Storage = firstScope.metroDependencyGraph<UserBindings>().storage
      storage.files.write("chapter", byteArrayOf(1))
      assertThat(storage.files.read("chapter")).isNotNull().isEqualTo(byteArrayOf(1))
    }
  }

  @Test
  fun `guest data is separate from application data`() = runTest {
    withApplication { graph ->
      val appStorage: Storage = graph.storage
      val userStorage: Storage =
        graph.userManager.activeSession.scope.metroDependencyGraph<UserBindings>().storage
      val key = stringPreferencesKey("value")

      appStorage.files.write("chapter", byteArrayOf(1))
      userStorage.files.write("chapter", byteArrayOf(2))
      appStorage.preferences("settings").edit { it[key] = "app" }
      userStorage.preferences("settings").edit { it[key] = "guest" }

      assertThat(appStorage.files.read("chapter")).isNotNull().isEqualTo(byteArrayOf(1))
      assertThat(userStorage.files.read("chapter")).isNotNull().isEqualTo(byteArrayOf(2))
      assertThat(appStorage.preferences("settings").data.first()[key]).isEqualTo("app")
      assertThat(userStorage.preferences("settings").data.first()[key]).isEqualTo("guest")
    }
  }

  @Test
  fun `application teardown cancels user work and closes user storage`() = runTest {
    val application = createApplication()
    val rootScope = application.rootScope
    try {
      val manager: UserManager = rootScope.metroDependencyGraph<Graph>().userManager
      val userScope = manager.activeSession.scope
      val storage: Storage = userScope.metroDependencyGraph<UserBindings>().storage
      val preferences = storage.preferences("settings")
      storage.files.write("chapter", byteArrayOf(1))
      val work = userScope.launch { awaitCancellation() }
      assertThat(work.isActive).isTrue()

      application.destroy()

      assertThat(userScope.isDestroyed()).isTrue()
      assertThat(work.isCancelled).isTrue()
      assertThat(manager.state.value).isEqualTo(UserSessionState.Starting)
      assertFailure { storage.files.read("chapter") }.isInstanceOf<CancellationException>()
      assertFailure { preferences.data.first() }.isInstanceOf<CancellationException>()
    } finally {
      if (!rootScope.isDestroyed()) {
        application.destroy()
      }
    }
  }

  @Test
  fun `guest data remains available after application recreation`() = runTest {
    val factory: Storage.Factory = InMemoryStorageFactory()
    val key = stringPreferencesKey("value")
    val userId =
      withApplication(factory) { graph ->
        val manager: UserManager = graph.userManager
        val userGraph = manager.activeSession.scope.metroDependencyGraph<UserBindings>()
        val storage: Storage = userGraph.storage
        storage.files.write("chapter", byteArrayOf(1))
        storage.preferences("settings").edit { it[key] = "guest" }
        userGraph.user.storageId
      }

    withApplication(factory) { graph ->
      val manager: UserManager = graph.userManager
      val userGraph = manager.activeSession.scope.metroDependencyGraph<UserBindings>()
      val storage: Storage = userGraph.storage

      assertThat(userGraph.user.storageId).isEqualTo(userId)
      assertThat(storage.files.read("chapter")).isNotNull().isEqualTo(byteArrayOf(1))
      assertThat(storage.preferences("settings").data.first()[key]).isEqualTo("guest")
    }
  }

  @Test
  fun `existing guests keep their legacy storage across an upgrade`() = runTest {
    val factory = InMemoryStorageFactory()
    val legacyJob = Job(backgroundScope.coroutineContext.job)
    val legacy =
      factory.create("user-guest", CoroutineScope(backgroundScope.coroutineContext + legacyJob))
    legacy.files.write("old-episode", byteArrayOf(1))
    legacyJob.cancelAndJoin()

    withApplication(factory) { graph ->
      val session = graph.userManager.activeSession
      assertThat(session.user.storageId).isNotEqualTo("guest")
      val storage = session.scope.metroDependencyGraph<UserBindings>().storage
      assertThat(storage.files.read("old-episode")).isNotNull().isEqualTo(byteArrayOf(1))
    }
  }

  @Test
  fun `sign-in and sign-out keep the guest scope and queue`() = runTest {
    val factory = InMemoryStorageFactory()
    val episode = FakePodcasts.queue.first().copy(feedUrl = "https://example.test/local-episode")
    val storageId =
      withApplication(factory) { graph ->
        val manager = graph.userManager
        val first = manager.activeSession
        val bindings = first.scope.metroDependencyGraph<UserBindings>()
        val scopedUser = bindings.user
        bindings.storage.files.write("episode", byteArrayOf(1))
        bindings.queue.save(episode)
        bindings.queue.episodes.filterNotNull().first { episode in it }

        manager.signIn()
        val signedIn = manager.awaitIdentity(isGuest = false)
        assertThat(signedIn.user.storageId).isEqualTo(first.user.storageId)
        assertThat(signedIn.scope).isSameInstanceAs(first.scope)
        assertThat(scopedUser.isGuest).isFalse()
        assertThat(scopedUser.storageId).isEqualTo(first.user.storageId)
        assertThat(first.user.isGuest).isTrue()

        manager.signOut(keepData = true)
        val signedOut = manager.awaitIdentity(isGuest = true)
        assertThat(signedOut.user.storageId).isEqualTo(first.user.storageId)
        assertThat(signedOut.scope).isSameInstanceAs(first.scope)
        assertThat(scopedUser.isGuest).isTrue()
        assertThat(scopedUser.storageId).isEqualTo(first.user.storageId)
        assertThat(episode in bindings.queue.episodes.filterNotNull().first()).isTrue()
        assertThat(bindings.storage.files.read("episode")).isNotNull().isEqualTo(byteArrayOf(1))

        manager.signIn()
        manager.awaitIdentity(isGuest = false).user.storageId
      }

    withApplication(factory) { graph ->
      val restored = graph.userManager.activeSession
      assertThat(restored.user.isGuest).isFalse()
      assertThat(restored.user.storageId).isEqualTo(storageId)
    }
  }

  @Test
  fun `wipe starts a new guest with preferences and resumes deletion after restart`() = runTest {
    val root = Files.createTempDirectory("storymile-session").toString().toPath()
    val platform =
      object : OkioStoragePlatform(FileSystem.SYSTEM, Dispatchers.IO) {
        override fun rootDirectory(): Path = root / "data"

        override fun cacheDirectory(): Path = root / "cache"
      }
    val disk = DefaultStorage.Factory(platform)
    val copying = CompletableDeferred<Unit>()
    val allowCopy = CompletableDeferred<Unit>()
    val allowDelete = CompletableDeferred<Unit>()
    val deleted = CompletableDeferred<String>()
    val storage =
      object : Storage.Factory by disk {
        override suspend fun copyPreferences(sourceNamespace: String, targetNamespace: String) {
          copying.complete(Unit)
          allowCopy.await()
          disk.copyPreferences(sourceNamespace = sourceNamespace, targetNamespace = targetNamespace)
        }

        override suspend fun deleteNamespace(namespace: String) {
          allowDelete.await()
          disk.deleteNamespace(namespace)
          deleted.complete(namespace)
        }
      }
    val speed = stringPreferencesKey("speed")
    val episode = FakePodcasts.queue.first().copy(feedUrl = "https://example.test/local-episode")
    try {
      val ids =
        withApplication(storage) { graph ->
          val manager = graph.userManager
          manager.signIn()
          val before = manager.awaitIdentity(isGuest = false)
          val bindings = before.scope.metroDependencyGraph<UserBindings>()
          bindings.storage.preferences("playback").edit { it[speed] = "1.5" }
          bindings.storage.files.write("audio", byteArrayOf(1))
          bindings.storage.cache.write("art", byteArrayOf(2))
          bindings.queue.save(episode)
          bindings.queue.episodes.filterNotNull().first { episode in it }

          manager.signOut(keepData = false)
          manager.signOut(keepData = true)
          copying.await()
          assertThat(manager.state.value).isEqualTo(UserSessionState.Wiping)
          assertThat(before.scope.isDestroyed()).isTrue()
          allowCopy.complete(Unit)

          val after = manager.awaitIdentity(isGuest = true)
          assertThat(after.user.storageId).isNotEqualTo(before.user.storageId)
          val next = after.scope.metroDependencyGraph<UserBindings>()
          assertThat(episode in next.queue.episodes.filterNotNull().first()).isFalse()
          assertThat(next.storage.files.read("audio")).isNull()
          assertThat(next.storage.cache.read("art")).isNull()
          assertThat(next.storage.preferences("playback").data.first()[speed]).isEqualTo("1.5")
          // Close the app with old data still pending deletion.
          before.user.storageId to after.user.storageId
        }
      allowDelete.complete(Unit)
      withApplication(storage) { graph ->
        assertThat(graph.userManager.activeSession.user.storageId).isEqualTo(ids.second)
        assertThat(deleted.await()).isEqualTo("user-${ids.first}")
        assertThat(disk.hasNamespace("user-${ids.first}")).isFalse()
      }
    } finally {
      allowCopy.complete(Unit)
      allowDelete.complete(Unit)
      FileSystem.SYSTEM.deleteRecursively(root)
    }
  }

  @Test
  fun `failed preference copy restores the signed-in scope and exposes failure`() = runTest {
    val factory =
      object : Storage.Factory by InMemoryStorageFactory() {
        override suspend fun copyPreferences(sourceNamespace: String, targetNamespace: String) {
          error("Could not copy preferences")
        }
      }
    withApplication(factory) { graph ->
      val manager = graph.userManager
      manager.signIn()
      val before = manager.awaitIdentity(isGuest = false)
      val storage = before.scope.metroDependencyGraph<UserBindings>().storage
      storage.files.write("episode", byteArrayOf(1))

      manager.signOut(keepData = false)
      val restored =
        manager.state.filterIsInstance<UserSessionState.Active>().first {
          it.operation == UserSessionState.Operation.FAILED
        }
      assertThat(restored.user).isEqualTo(before.user)
      assertThat(restored.scope).isNotSameInstanceAs(before.scope)
      assertThat(before.scope.isDestroyed()).isTrue()
      val remaining = restored.scope.metroDependencyGraph<UserBindings>().storage
      assertThat(remaining.files.read("episode")).isNotNull().isEqualTo(byteArrayOf(1))
    }
  }

  private suspend fun UserManager.awaitIdentity(isGuest: Boolean): UserSessionState.Active =
    state.filterIsInstance<UserSessionState.Active>().first {
      it.user.isGuest == isGuest && it.operation == UserSessionState.Operation.IDLE
    }

  private suspend fun createApplication(
    storageFactory: Storage.Factory = InMemoryStorageFactory(),
  ): KmpApplication {
    val application = KmpApplication {
      createGraphFactory<Graph.Factory>().create(it, storageFactory)
    }
    application.awaitReady()
    return application
  }

  private suspend fun <T> withApplication(
    storageFactory: Storage.Factory = InMemoryStorageFactory(),
    block: suspend (Graph) -> T,
  ): T {
    val application = createApplication(storageFactory)
    val graph = application.rootScope.metroDependencyGraph<Graph>()
    try {
      return block(graph)
    } finally {
      application.destroy()
      graph.appScopeCoroutineScopeScoped.coroutineContext.job.join()
    }
  }

  @DependencyGraph(
    AppScope::class,
    excludes =
      [DefaultStorage.Factory::class, RuntimeModeStorageFactory::class, TestStorageBindings::class],
  )
  interface Graph : AppGraph {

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
    val user: User
    val queue: QueueRepository

    @ForScope(UserScope::class) val storage: Storage
  }
}
