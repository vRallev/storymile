package software.ralf.storymile.user

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.SingleIn
import kotlin.concurrent.Volatile
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import software.ralf.app.platform.inject.metro.ContributesScoped
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.Scoped
import software.ralf.app.platform.scope.coroutine.addCoroutineScopeScoped
import software.ralf.app.platform.scope.di.metro.addMetroDependencyGraph
import software.ralf.app.platform.scope.register
import software.ralf.storymile.storage.Storage

@SingleIn(AppScope::class)
@ContributesScoped(AppScope::class)
class UserManagerImpl(
  private val userGraphFactory: UserGraph.Factory,
  private val storageFactory: Storage.Factory,
  @ForScope(AppScope::class) appStorage: Storage,
  @ForScope(AppScope::class) private val coroutineScope: CoroutineScope,
) : UserManager, Scoped {
  private val preferences = appStorage.preferences("user-session")

  @Volatile private var startup: Deferred<Unit>? = null

  override val state: StateFlow<UserSessionState>
    field = MutableStateFlow<UserSessionState>(UserSessionState.Starting)

  override fun onEnterScope(scope: Scope) {
    startup = coroutineScope.async {
      val user = preferences.data.first().readGuest() ?: createGuest()
      val graph = userGraphFactory.createUserGraph(user = user, storageNamespace = user.namespace)
      currentCoroutineContext().ensureActive()
      val userScope =
        scope.buildChild("user-${user.storageId}") {
          addMetroDependencyGraph(graph)
          addCoroutineScopeScoped(graph.coroutineOwner)
        }
      userScope.register(graph.userScopedInstances)
      currentCoroutineContext().ensureActive()
      state.value = UserSessionState.Active(user = user, scope = userScope)
    }
  }

  override fun onExitScope() {
    startup = null
    state.value = UserSessionState.Starting
  }

  override suspend fun awaitReady() {
    checkNotNull(startup) { "The user manager is not active." }.await()
  }

  private suspend fun createGuest(): GuestUser {
    val storageId = Uuid.random().toHexString()
    val namespace =
      if (storageFactory.hasNamespace(legacyGuestNamespace)) legacyGuestNamespace
      else "user-$storageId"

    val saved = preferences.edit {
      if (it[storageIdKey] == null) {
        it[storageIdKey] = storageId
        it[namespaceKey] = namespace
      }
    }
    return checkNotNull(saved.readGuest())
  }

  private fun Preferences.readGuest(): GuestUser? {
    val storageId = this[storageIdKey] ?: return null
    return GuestUser(storageId = storageId, namespace = this[namespaceKey] ?: "user-$storageId")
  }

  private companion object {
    const val legacyGuestNamespace = "user-guest"
    val storageIdKey = stringPreferencesKey("storage-id")
    val namespaceKey = stringPreferencesKey("namespace")
  }
}
