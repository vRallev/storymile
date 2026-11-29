package software.ralf.storymile

import androidx.datastore.core.DataStore
import androidx.datastore.core.IOException
import androidx.datastore.preferences.core.Preferences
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
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import software.ralf.app.platform.scope.RootScopeProvider
import software.ralf.app.platform.scope.coroutine.MainCoroutineDispatcher
import software.ralf.app.platform.scope.coroutine.launch
import software.ralf.app.platform.scope.di.metro.metroDependencyGraph
import software.ralf.storymile.storage.DefaultStorage
import software.ralf.storymile.storage.InMemoryStorageFactory
import software.ralf.storymile.storage.RuntimeModeStorageFactory
import software.ralf.storymile.storage.Storage
import software.ralf.storymile.user.SubscriptionTier
import software.ralf.storymile.user.User
import software.ralf.storymile.user.UserManager
import software.ralf.storymile.user.UserManager.ProfileWipeState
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
  fun `account and local profile survive application recreation`() = runTest {
    val factory: Storage.Factory = InMemoryStorageFactory()
    val key = stringPreferencesKey("value")
    val storageId =
      withApplication(factory) { graph ->
        val manager = graph.userManager
        val scope = manager.userScope.value
        val userGraph = scope.metroDependencyGraph<UserBindings>()
        val storage = userGraph.storage
        val users = userGraph.user
        val guest = users.value
        val id = guest.storageId
        assertThat(id.matches(Regex("[1-9][0-9]{4}"))).isTrue()
        storage.files.write("chapter", byteArrayOf(1))
        storage.preferences("settings").edit { it[key] = "guest" }

        manager.setSubscriptionTier(SubscriptionTier.PLUS)
        manager.setSignedIn(signedIn = true)
        val signedIn = users.first { !it.isGuest }
        assertThat(signedIn.subscriptionTier).isEqualTo(SubscriptionTier.BASIC)
        assertThat(signedIn.storageId).isEqualTo(id)
        assertThat(guest.isGuest).isTrue()
        assertThat(manager.userScope.value).isSameInstanceAs(scope)

        manager.setSubscriptionTier(SubscriptionTier.PLUS)
        val plus = users.first { it.subscriptionTier == SubscriptionTier.PLUS }
        assertThat(plus.storageId).isEqualTo(id)
        assertThat(signedIn.subscriptionTier).isEqualTo(SubscriptionTier.BASIC)
        assertThat(manager.userScope.value).isSameInstanceAs(scope)
        id
      }

    withApplication(factory) { graph ->
      val manager = graph.userManager
      val scope = manager.userScope.value
      val userGraph = scope.metroDependencyGraph<UserBindings>()
      val user = userGraph.user.value
      assertThat(user.isGuest).isFalse()
      assertThat(user.subscriptionTier).isEqualTo(SubscriptionTier.PLUS)
      assertThat(user.storageId).isEqualTo(storageId)
      assertThat(userGraph.storage.files.read("chapter")).isNotNull().isEqualTo(byteArrayOf(1))
      assertThat(userGraph.storage.preferences("settings").data.first()[key]).isEqualTo("guest")

      manager.setSignedIn(signedIn = false)
      val guest = userGraph.user.first { it.isGuest }
      assertThat(guest.subscriptionTier).isEqualTo(SubscriptionTier.BASIC)
      assertThat(guest.storageId).isEqualTo(storageId)
      assertThat(manager.userScope.value).isSameInstanceAs(scope)
    }

    withApplication(factory) { graph ->
      val user = graph.userManager.userScope.value.metroDependencyGraph<UserBindings>().user.value
      assertThat(user.isGuest).isTrue()
      assertThat(user.subscriptionTier).isEqualTo(SubscriptionTier.BASIC)
      assertThat(user.storageId).isEqualTo(storageId)
    }
  }

  @Test
  fun `restoring an account with an unknown tier keeps it signed in on basic`() = runTest {
    val factory: Storage.Factory = InMemoryStorageFactory()
    withApplication(factory) { graph ->
      val storage = graph.userManager.userScope.value.metroDependencyGraph<UserBindings>().storage
      storage.preferences("account").edit {
        it[stringPreferencesKey("user")] = """{"signedIn":true,"subscriptionTier":"FUTURE"}"""
      }
    }

    withApplication(factory) { graph ->
      val user = graph.userManager.userScope.value.metroDependencyGraph<UserBindings>().user.value
      assertThat(user.isGuest).isFalse()
      assertThat(user.subscriptionTier).isEqualTo(SubscriptionTier.BASIC)
    }
  }

  @Test
  fun `wipe selects an empty guest and resumes deleting the old profile after relaunch`() =
    runTest {
      val backingStorage: Storage.Factory = InMemoryStorageFactory()
      val failNextProfileWrite = AtomicBoolean()
      val deletionStarted = CompletableDeferred<String>()
      val deletionCompleted = CompletableDeferred<String>()
      val factory =
        object : Storage.Factory by backingStorage {
          override fun create(
            namespace: String,
            coroutineScope: CoroutineScope,
            mustBePersistent: Boolean,
          ): Storage {
            val storage =
              backingStorage.create(
                namespace = namespace,
                coroutineScope = coroutineScope,
                mustBePersistent = mustBePersistent,
              )
            if (namespace != "common") {
              return storage
            }
            return object : Storage by storage {
              override fun preferences(name: String): DataStore<Preferences> {
                val store = storage.preferences(name)
                if (name != "user_profile") {
                  return store
                }
                return object : DataStore<Preferences> by store {
                  override suspend fun updateData(
                    transform: suspend (Preferences) -> Preferences,
                  ): Preferences {
                    if (failNextProfileWrite.getAndSet(false)) {
                      throw IOException("Cannot save the profile selection")
                    }
                    return store.updateData(transform)
                  }
                }
              }
            }
          }

          override suspend fun delete(namespace: String) {
            if (deletionStarted.complete(namespace)) {
              awaitCancellation()
            }
            backingStorage.delete(namespace)
            deletionCompleted.complete(namespace)
          }
        }
      val setting = stringPreferencesKey("value")
      val application = createApplication(factory)
      val graph = application.rootScope.metroDependencyGraph<Graph>()
      val (oldId, guestId) =
        try {
          val manager = graph.userManager
          val oldScope = manager.userScope.value
          val old = oldScope.metroDependencyGraph<UserBindings>()
          manager.setSignedIn(signedIn = true)
          val signedIn = old.user.first { !it.isGuest }
          old.storage.files.directory("downloads").write("episode", byteArrayOf(1))
          old.storage.preferences("settings").edit { it[setting] = "old" }
          graph.storage.preferences("settings").edit { it[setting] = "common" }

          failNextProfileWrite.set(true)
          manager.signOutAndWipeStorage(signedIn.storageId)
          manager.profileWipeState.first { it == ProfileWipeState.FAILED }
          assertThat(manager.userScope.value).isSameInstanceAs(oldScope)
          assertThat(old.user.value).isEqualTo(signedIn)
          assertThat(deletionStarted.isCompleted).isFalse()

          manager.signOutAndWipeStorage(signedIn.storageId)
          val guestScope = manager.userScope.first { it !== oldScope }
          manager.profileWipeState.first { it == ProfileWipeState.IDLE }
          val guest = guestScope.metroDependencyGraph<UserBindings>()
          assertThat(guest.user.value.isGuest).isTrue()
          assertThat(guest.user.value.subscriptionTier).isEqualTo(SubscriptionTier.BASIC)
          assertThat(guest.user.value.storageId).isNotEqualTo(signedIn.storageId)
          assertThat(guest.storage.files.directory("downloads").read("episode")).isNull()
          assertThat(guest.storage.preferences("settings").data.first()[setting]).isNull()
          assertThat(deletionStarted.await()).isEqualTo("user-${signedIn.storageId}")
          assertThat(oldScope.isDestroyed()).isTrue()
          manager.signOutAndWipeStorage(signedIn.storageId)
          withContext(graph.mainDispatcher) {
            assertThat(manager.userScope.value).isSameInstanceAs(guestScope)
          }
          signedIn.storageId to guest.user.value.storageId
        } finally {
          application.destroy()
          graph.appScopeCoroutineScopeScoped.coroutineContext.job.join()
        }

      withApplication(factory) { relaunched ->
        val guest =
          relaunched.userManager.userScope.value.metroDependencyGraph<UserBindings>().user.value
        assertThat(guest.storageId).isEqualTo(guestId)
        assertThat(guest.isGuest).isTrue()
        assertThat(deletionCompleted.await()).isEqualTo("user-$oldId")
        val retiredStorage = backingStorage.create("user-$oldId", backgroundScope)
        assertThat(retiredStorage.files.directory("downloads").read("episode")).isNull()
        assertThat(retiredStorage.preferences("settings").data.first()[setting]).isNull()
        assertThat(relaunched.storage.preferences("settings").data.first()[setting])
          .isEqualTo("common")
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
    @MainCoroutineDispatcher val mainDispatcher: CoroutineDispatcher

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
