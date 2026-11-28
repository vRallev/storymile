package software.ralf.storymile.user

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.SingleIn
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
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
      val saved = preferences.data.first()
      val user = saved.readUser() ?: createGuest()
      val initial = startSession(parent = scope, snapshot = user)
      session = initial
      state.value = initial.activeState()
      for (namespace in saved[pendingDeletionKey].orEmpty() - user.namespace) {
        deleteInBackground(namespace)
      }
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
    changeAccount(isGuest = false, keepData = true)
  }

  override fun signOut(keepData: Boolean) {
    changeAccount(isGuest = true, keepData = keepData)
  }

  private fun changeAccount(isGuest: Boolean, keepData: Boolean) {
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
        if (keepData) {
          val updated = activeSession.user.snapshot.copy(isGuest = isGuest)
          preferences.edit { it[isGuestKey] = isGuest }
          ensureActive()
          activeSession.user.snapshot = updated
          state.compareAndSet(pending, activeSession.activeState())
        } else {
          wipeStorage(pending = pending, current = activeSession)
        }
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
    val started =
      Session(scope = scope, user = user, owner = graph.coroutineOwner.coroutineContext.job)
    try {
      context.ensureActive()
      scope.register(graph.userScopedInstances)
      context.ensureActive()
    } catch (exception: Exception) {
      started.close()
      throw exception
    }
    return started
  }

  private suspend fun wipeStorage(pending: UserSessionState.Active, current: Session) {
    val previous = current.user.snapshot
    val parent = checkNotNull(current.scope.parent)
    val guest = newGuest()
    // A restart during the copy can delete the unfinished destination.
    preferences.edit {
      it[pendingDeletionKey] = it[pendingDeletionKey].orEmpty() + guest.namespace
    }
    if (!state.compareAndSet(pending, UserSessionState.Wiping)) {
      return
    }

    var replacement: Session? = null
    try {
      current.close()
      storageFactory.copyPreferences(
        sourceNamespace = previous.namespace,
        targetNamespace = guest.namespace,
      )
      replacement = startSession(parent = parent, snapshot = guest)
      preferences.edit {
        it.writeUser(guest)
        it[pendingDeletionKey] =
          it[pendingDeletionKey].orEmpty() - guest.namespace + previous.namespace
      }
    } catch (exception: CancellationException) {
      replacement?.close()
      throw exception
    } catch (exception: Exception) {
      replacement?.close()
      deleteInBackground(guest.namespace)
      val restored = startSession(parent = parent, snapshot = previous)
      session = restored
      state.compareAndSet(
        UserSessionState.Wiping,
        restored.activeState(UserSessionState.Operation.FAILED),
      )
      this.logger.e(exception) { "Could not replace user storage." }
      return
    }

    val next = checkNotNull(replacement)
    session = next
    state.compareAndSet(UserSessionState.Wiping, next.activeState())
    deleteInBackground(previous.namespace)
  }

  private fun deleteInBackground(namespace: String) {
    coroutineScope.launch {
      while (true) {
        try {
          if (preferences.data.first().readUser()?.namespace == namespace) {
            return@launch
          }
          storageFactory.deleteNamespace(namespace)
          preferences.edit { it[pendingDeletionKey] = it[pendingDeletionKey].orEmpty() - namespace }
          return@launch
        } catch (exception: CancellationException) {
          throw exception
        } catch (exception: Exception) {
          this@UserManagerImpl.logger.e(exception) { "Could not delete retired user storage." }
          delay(30.seconds)
        }
      }
    }
  }

  private suspend fun createGuest(): LocalUser {
    val legacy = storageFactory.hasNamespace(legacyGuestNamespace)
    val initial = newGuest(namespace = legacyGuestNamespace.takeIf { legacy })
    val saved = preferences.edit {
      if (it[storageIdKey] == null) {
        it.writeUser(initial)
      }
    }
    return checkNotNull(saved.readUser())
  }

  private fun newGuest(namespace: String? = null): LocalUser {
    val storageId = Uuid.random().toHexString()
    return LocalUser(storageId = storageId, namespace = namespace ?: "user-$storageId")
  }

  private fun MutablePreferences.writeUser(user: LocalUser) {
    this[storageIdKey] = user.storageId
    this[namespaceKey] = user.namespace
    this[isGuestKey] = user.isGuest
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
    val pendingDeletionKey = stringSetPreferencesKey("pending-deletion")
  }

  private class ScopedUser(initial: LocalUser) : User {
    @Volatile var snapshot: LocalUser = initial

    override val storageId: String = initial.storageId

    override val isGuest: Boolean
      get() = snapshot.isGuest

    override val subscriptionTier: SubscriptionTier
      get() = snapshot.subscriptionTier
  }

  private class Session(val scope: Scope, val user: ScopedUser, private val owner: Job) {
    fun activeState(operation: UserSessionState.Operation = UserSessionState.Operation.IDLE) =
      UserSessionState.Active(user = user.snapshot, scope = scope, operation = operation)

    suspend fun close() {
      if (!scope.isDestroyed()) {
        scope.destroy()
      }
      // Room and DataStore must finish closing before storage is copied or reopened.
      owner.join()
    }
  }
}
