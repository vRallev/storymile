package software.ralf.storymile

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotNull
import assertk.assertions.isNotSameInstanceAs
import assertk.assertions.isSameInstanceAs
import assertk.assertions.isTrue
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.createGraphFactory
import kotlin.test.Test
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import software.ralf.app.platform.scope.RootScopeProvider
import software.ralf.app.platform.scope.coroutine.launch
import software.ralf.app.platform.scope.di.metro.metroDependencyGraph
import software.ralf.storymile.storage.DefaultStorage
import software.ralf.storymile.storage.InMemoryStorageFactory
import software.ralf.storymile.storage.RuntimeModeStorageFactory
import software.ralf.storymile.storage.Storage
import software.ralf.storymile.user.SubscriptionTier
import software.ralf.storymile.user.UserManager
import software.ralf.storymile.user.UserScope
import software.ralf.storymile.user.UserSession

class UserScopeTest {
  @Test
  fun `application exposes the same guest session as its user graph`() = runTest {
    val application = KmpApplication {
      val graph = createGraphFactory<Graph.Factory>().create(it, InMemoryStorageFactory())
      assertFailure { graph.userManager.userSession }.isInstanceOf<IllegalStateException>()
      graph
    }
    try {
      application.awaitReady()
      val manager: UserManager = application.rootScope.metroDependencyGraph<Graph>().userManager
      val session = manager.userSession.first()
      val user = session.user.value
      assertThat(user.isGuest).isTrue()
      assertThat(user.subscriptionTier).isEqualTo(SubscriptionTier.BASIC)
      assertThat(session.scope.metroDependencyGraph<UserBindings>().userSession)
        .isSameInstanceAs(session)
      assertThat(session.scope.isDestroyed()).isFalse()
    } finally {
      application.destroy()
    }
  }

  @Test
  fun `each application owns a separate guest session and scope`() = runTest {
    withApplication { firstGraph ->
      val firstManager: UserManager = firstGraph.userManager
      val firstSession = firstManager.userSession.value
      val closedManager = withApplication { secondGraph ->
        val secondManager: UserManager = secondGraph.userManager
        val secondSession = secondManager.userSession.value
        assertThat(secondSession).isNotSameInstanceAs(firstSession)
        assertThat(secondSession.scope).isNotSameInstanceAs(firstSession.scope)
        assertThat(secondSession.user).isNotSameInstanceAs(firstSession.user)
        assertThat(firstManager.userSession.value).isSameInstanceAs(firstSession)
        secondManager
      }

      assertFailure { closedManager.userSession }.isInstanceOf<IllegalStateException>()
      assertThat(firstManager.userSession.value).isSameInstanceAs(firstSession)
      assertThat(firstSession.scope.isDestroyed()).isFalse()
      val storage: Storage = firstSession.scope.metroDependencyGraph<UserBindings>().storage
      storage.files.write("chapter", byteArrayOf(1))
      assertThat(storage.files.read("chapter")).isNotNull().isEqualTo(byteArrayOf(1))
    }
  }

  @Test
  fun `guest data is separate from application data`() = runTest {
    withApplication { graph ->
      val appStorage: Storage = graph.storage
      val userStorage: Storage =
        graph.userManager.userSession.value.scope.metroDependencyGraph<UserBindings>().storage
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
      val userScope = manager.userSession.value.scope
      val storage: Storage = userScope.metroDependencyGraph<UserBindings>().storage
      val preferences = storage.preferences("settings")
      storage.files.write("chapter", byteArrayOf(1))
      val work = userScope.launch { awaitCancellation() }
      assertThat(work.isActive).isTrue()

      application.destroy()

      assertThat(userScope.isDestroyed()).isTrue()
      assertThat(work.isCancelled).isTrue()
      assertFailure { manager.userSession }.isInstanceOf<IllegalStateException>()
      assertFailure { storage.files.read("chapter") }.isInstanceOf<CancellationException>()
      assertFailure { preferences.data.first() }.isInstanceOf<CancellationException>()
    } finally {
      if (!rootScope.isDestroyed()) {
        application.destroy()
      }
    }
  }

  @Test
  fun `account and local profile survive application recreation`() = runTest {
    val factory: Storage.Factory = InMemoryStorageFactory()
    val key = stringPreferencesKey("value")
    val storageId =
      withApplication(factory) { graph ->
        val manager = graph.userManager
        val session = manager.userSession.value
        val userGraph = session.scope.metroDependencyGraph<UserBindings>()
        val storage = userGraph.storage
        val guest = session.user.value
        assertThat(session.storageId.matches(Regex("[1-9][0-9]{4}"))).isTrue()
        storage.files.write("chapter", byteArrayOf(1))
        storage.preferences("settings").edit { it[key] = "guest" }

        userGraph.userSession.setSignedIn(signedIn = true)
        val signedIn = session.user.first { !it.isGuest }
        assertThat(signedIn.subscriptionTier).isEqualTo(SubscriptionTier.BASIC)
        assertThat(guest.isGuest).isTrue()
        assertThat(manager.userSession.value).isSameInstanceAs(session)

        session.storageId
      }

    withApplication(factory) { graph ->
      val manager = graph.userManager
      val session = manager.userSession.value
      val userGraph = session.scope.metroDependencyGraph<UserBindings>()
      val user = session.user.value
      assertThat(user.isGuest).isFalse()
      assertThat(user.subscriptionTier).isEqualTo(SubscriptionTier.BASIC)
      assertThat(session.storageId).isEqualTo(storageId)
      assertThat(userGraph.storage.files.read("chapter")).isNotNull().isEqualTo(byteArrayOf(1))
      assertThat(userGraph.storage.preferences("settings").data.first()[key]).isEqualTo("guest")

      session.setSignedIn(signedIn = false)
      val guest = userGraph.userSession.user.first { it.isGuest }
      assertThat(guest.subscriptionTier).isEqualTo(SubscriptionTier.BASIC)
      assertThat(manager.userSession.value).isSameInstanceAs(session)
    }

    withApplication(factory) { graph ->
      val session = graph.userManager.userSession.value
      val user = session.user.value
      assertThat(user.isGuest).isTrue()
      assertThat(user.subscriptionTier).isEqualTo(SubscriptionTier.BASIC)
      assertThat(session.storageId).isEqualTo(storageId)
    }
  }

  @Test
  fun `restoring an account with an unknown tier keeps it signed in on basic`() = runTest {
    val factory: Storage.Factory = InMemoryStorageFactory()
    withApplication(factory) { graph ->
      val storage =
        graph.userManager.userSession.value.scope.metroDependencyGraph<UserBindings>().storage
      storage.preferences("account").edit {
        it[stringPreferencesKey("user")] = """{"signedIn":true,"subscriptionTier":"FUTURE"}"""
      }
    }

    withApplication(factory) { graph ->
      val user = graph.userManager.userSession.value.user.value
      assertThat(user.isGuest).isFalse()
      assertThat(user.subscriptionTier).isEqualTo(SubscriptionTier.BASIC)
    }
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
    try {
      return block(application.rootScope.metroDependencyGraph<Graph>())
    } finally {
      application.destroy()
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
    val userSession: UserSession

    @ForScope(UserScope::class) val storage: Storage
  }
}
