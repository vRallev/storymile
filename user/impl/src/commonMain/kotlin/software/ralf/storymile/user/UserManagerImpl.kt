package software.ralf.storymile.user

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.SingleIn
import kotlin.concurrent.Volatile
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import software.ralf.app.platform.inject.metro.ContributesScoped
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.Scoped
import software.ralf.app.platform.scope.coroutine.addCoroutineScopeScoped
import software.ralf.app.platform.scope.di.metro.addMetroDependencyGraph
import software.ralf.app.platform.scope.register
import software.ralf.storymile.logging.Logger.Companion.logger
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
  @Volatile private var session: Session? = null

  override val state: StateFlow<UserSessionState>
    field = MutableStateFlow<UserSessionState>(UserSessionState.Starting)

  override fun onEnterScope(scope: Scope) {
    startup = coroutineScope.async {
      val user = preferences.data.first().readUser() ?: createGuest()
      val initial = startSession(parent = scope, snapshot = user)
      session = initial
      state.value = initial.activeState()
    }
  }

  override fun onExitScope() {
    startup = null
    state.value = UserSessionState.Starting
    session = null
  }

  override suspend fun awaitReady() {
    checkNotNull(startup) { "The user manager is not active." }.await()
  }

  override fun signIn() {
    changeIdentity(isGuest = false)
  }

  override fun signOut() {
    changeIdentity(isGuest = true)
  }

  private fun changeIdentity(isGuest: Boolean) {
    val current = state.value as? UserSessionState.Active ?: return
    val activeSession = session ?: return
    if (
      current.user.isGuest == isGuest ||
        (current.operation != UserSessionState.Operation.IDLE &&
          current.operation != UserSessionState.Operation.FAILED)
    ) {
      return
    }
    val operation =
      if (isGuest) UserSessionState.Operation.SIGNING_OUT else UserSessionState.Operation.SIGNING_IN
    val pending = current.copy(operation = operation)
    if (!state.compareAndSet(current, pending)) {
      return
    }
    coroutineScope.launch {
      try {
        val updated = activeSession.user.snapshot.copy(isGuest = isGuest)
        preferences.edit { it[isGuestKey] = isGuest }
        ensureActive()
        activeSession.user.snapshot = updated
        state.compareAndSet(pending, activeSession.activeState())
      } catch (exception: CancellationException) {
        throw exception
      } catch (exception: Exception) {
        this@UserManagerImpl.logger.e(exception) { "Could not update the user session." }
        state.compareAndSet(pending, current.copy(operation = UserSessionState.Operation.FAILED))
      }
    }
  }

  private suspend fun startSession(parent: Scope, snapshot: LocalUser): Session {
    val user = ScopedUser(snapshot)
    val graph = userGraphFactory.createUserGraph(user = user, storageNamespace = snapshot.namespace)
    val context = currentCoroutineContext()
    context.ensureActive()
    val scope =
      parent.buildChild("user-${user.storageId}") {
        addMetroDependencyGraph(graph)
        addCoroutineScopeScoped(graph.coroutineOwner)
      }
    scope.register(graph.userScopedInstances)
    context.ensureActive()
    return Session(scope = scope, user = user)
  }

  private suspend fun createGuest(): LocalUser {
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
    return checkNotNull(saved.readUser())
  }

  private fun Preferences.readUser(): LocalUser? {
    val storageId = this[storageIdKey] ?: return null
    return LocalUser(
      storageId = storageId,
      namespace = this[namespaceKey] ?: "user-$storageId",
      isGuest = this[isGuestKey] ?: true,
    )
  }

  private companion object {
    const val legacyGuestNamespace = "user-guest"
    val storageIdKey = stringPreferencesKey("storage-id")
    val namespaceKey = stringPreferencesKey("namespace")
    val isGuestKey = booleanPreferencesKey("is-guest")
  }

  private class ScopedUser(initial: LocalUser) : User {
    @Volatile var snapshot: LocalUser = initial

    override val storageId: String = initial.storageId

    override val isGuest: Boolean
      get() = snapshot.isGuest

    override val subscriptionTier: SubscriptionTier
      get() = snapshot.subscriptionTier
  }

  private class Session(val scope: Scope, val user: ScopedUser) {
    fun activeState() = UserSessionState.Active(user = user.snapshot, scope = scope)
  }
}
