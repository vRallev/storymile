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
import kotlinx.coroutines.flow.StateFlow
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
import software.ralf.storymile.user.User
import software.ralf.storymile.user.UserManager
import software.ralf.storymile.user.UserScope

class UserScopeTest {
  @Test
  fun `application starts with a guest bound to its user scope`() = runTest {
    val application = KmpApplication {
      val graph = createGraphFactory<Graph.Factory>().create(it, InMemoryStorageFactory())
      assertFailure { graph.userManager.userScope }.isInstanceOf<IllegalStateException>()
      graph
    }
    try {
      application.awaitReady()
      val manager: UserManager = application.rootScope.metroDependencyGraph<Graph>().userManager
      val userScope = manager.userScope.first()
      val user = userScope.metroDependencyGraph<UserBindings>().user.value
      assertThat(user.isGuest).isTrue()
      assertThat(user.subscriptionTier).isEqualTo(SubscriptionTier.BASIC)
      assertThat(manager.userScope.value).isSameInstanceAs(userScope)
      assertThat(userScope.isDestroyed()).isFalse()
    } finally {
      application.destroy()
    }
  }

  @Test
  fun `each application owns a separate guest and scope`() = runTest {
    withApplication { firstGraph ->
      val firstManager: UserManager = firstGraph.userManager
      val firstScope = firstManager.userScope.value
      val first = firstScope.metroDependencyGraph<UserBindings>().user
      val second = withApplication { secondGraph ->
        val secondManager: UserManager = secondGraph.userManager
        val second = secondManager.userScope.value.metroDependencyGraph<UserBindings>().user
        assertThat(second).isNotSameInstanceAs(first)
        assertThat(secondManager.userScope.value).isNotSameInstanceAs(firstScope)
        assertThat(firstManager.userScope.value).isSameInstanceAs(firstScope)
        secondManager
      }

      assertFailure { second.userScope }.isInstanceOf<IllegalStateException>()
      assertThat(firstManager.userScope.value).isSameInstanceAs(firstScope)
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
        graph.userManager.userScope.value.metroDependencyGraph<UserBindings>().storage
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
      val userScope = manager.userScope.value
      val storage: Storage = userScope.metroDependencyGraph<UserBindings>().storage
      val preferences = storage.preferences("settings")
      storage.files.write("chapter", byteArrayOf(1))
      val work = userScope.launch { awaitCancellation() }
      assertThat(work.isActive).isTrue()

      application.destroy()

      assertThat(userScope.isDestroyed()).isTrue()
      assertThat(work.isCancelled).isTrue()
      assertFailure { manager.userScope }.isInstanceOf<IllegalStateException>()
      assertFailure { storage.files.read("chapter") }.isInstanceOf<CancellationException>()
      assertFailure { preferences.data.first() }.isInstanceOf<CancellationException>()
    } finally {
      if (!rootScope.isDestroyed()) {
        application.destroy()
      }
    }
  }

  @Test
  fun `local profile survives account changes and application recreation`() = runTest {
    val factory: Storage.Factory = InMemoryStorageFactory()
    val key = stringPreferencesKey("value")
    val storageId =
      withApplication(factory) { graph ->
        val manager: UserManager = graph.userManager
        val scope = manager.userScope.value
        val userGraph = scope.metroDependencyGraph<UserBindings>()
        val storage: Storage = userGraph.storage
        val users = userGraph.user
        val guest = users.value
        val id = guest.storageId
        assertThat(id.matches(Regex("[1-9][0-9]{4}"))).isTrue()
        storage.files.write("chapter", byteArrayOf(1))
        storage.preferences("settings").edit { it[key] = "guest" }

        fun assertCurrentUser(isGuest: Boolean, tier: SubscriptionTier) {
          val user = users.value
          assertThat(user.storageId).isEqualTo(id)
          assertThat(user.isGuest).isEqualTo(isGuest)
          assertThat(user.subscriptionTier).isEqualTo(tier)
          assertThat(manager.userScope.value).isSameInstanceAs(scope)
        }

        manager.setSignedIn(signedIn = true)
        assertCurrentUser(isGuest = false, tier = SubscriptionTier.BASIC)
        assertThat(guest.isGuest).isTrue()

        val signedIn = users.value
        manager.setSubscriptionTier(SubscriptionTier.PLUS)
        assertCurrentUser(isGuest = false, tier = SubscriptionTier.PLUS)
        assertThat(signedIn.subscriptionTier).isEqualTo(SubscriptionTier.BASIC)

        manager.setSignedIn(signedIn = false)
        assertCurrentUser(isGuest = true, tier = SubscriptionTier.BASIC)
        manager.setSubscriptionTier(SubscriptionTier.PLUS)
        assertCurrentUser(isGuest = true, tier = SubscriptionTier.BASIC)
        assertThat(storage.files.read("chapter")).isNotNull().isEqualTo(byteArrayOf(1))
        id
      }

    withApplication(factory) { graph ->
      val manager: UserManager = graph.userManager
      val userGraph = manager.userScope.value.metroDependencyGraph<UserBindings>()
      val storage: Storage = userGraph.storage

      assertThat(userGraph.user.value.storageId).isEqualTo(storageId)
      assertThat(storage.files.read("chapter")).isNotNull().isEqualTo(byteArrayOf(1))
      assertThat(storage.preferences("settings").data.first()[key]).isEqualTo("guest")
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
    val user: StateFlow<User>

    @ForScope(UserScope::class) val storage: Storage
  }
}
