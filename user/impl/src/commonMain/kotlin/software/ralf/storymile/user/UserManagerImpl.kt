package software.ralf.storymile.user

import androidx.datastore.core.IOException
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.Scoped
import software.ralf.app.platform.scope.coroutine.MainCoroutineDispatcher
import software.ralf.app.platform.scope.coroutine.addCoroutineScopeScoped
import software.ralf.app.platform.scope.coroutine.coroutineScope
import software.ralf.app.platform.scope.coroutine.destroyAndWait
import software.ralf.app.platform.scope.di.metro.addMetroDependencyGraph
import software.ralf.app.platform.scope.di.metro.metroDependencyGraph
import software.ralf.app.platform.scope.register
import software.ralf.storymile.launchanimation.LaunchBlocker
import software.ralf.storymile.logging.Logger.Companion.logger
import software.ralf.storymile.storage.Storage
import software.ralf.storymile.user.UserManager.ProfileWipeState

@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<UserManager>())
@ContributesIntoSet(AppScope::class, binding = binding<@ForScope(AppScope::class) Scoped>())
@ContributesIntoSet(AppScope::class, binding = binding<LaunchBlocker>())
class UserManagerImpl(
  private val userGraphFactory: UserGraph.Factory,
  @ForScope(AppScope::class) appStorage: Storage,
  private val storageFactory: Storage.Factory,
  @ForScope(AppScope::class) private val appCoroutineScope: CoroutineScope,
  @MainCoroutineDispatcher private val mainDispatcher: CoroutineDispatcher,
) : UserManager, Scoped, LaunchBlocker {
  private val profilePreferences by lazy { appStorage.preferences("user_profile") }
  private var startup: Deferred<Unit>? = null
  private var sessionFlowOrNull: MutableStateFlow<UserSession>? = null

  override val userSession: StateFlow<UserSession>
    get() = checkNotNull(sessionFlowOrNull) { "The user session is not active." }

  override val profileWipeState: StateFlow<ProfileWipeState>
    field = MutableStateFlow(ProfileWipeState.IDLE)

  override fun onEnterScope(scope: Scope) {
    startup =
      scope.coroutineScope().async {
        val preferences = profilePreferences.edit {
          if (it[storageIdKey] == null) {
            it[storageIdKey] = newStorageId(it[pendingDeletionsKey].orEmpty())
          }
        }
        ensureActive()
        val storageId = checkNotNull(preferences[storageIdKey])
        val session = scope.buildUserSession(storageId = storageId, restoreAccount = true)
        ensureActive()
        sessionFlowOrNull = MutableStateFlow(session)
        session.scope.register(session.scope.metroDependencyGraph<UserGraph>().userScopedInstances)
        appCoroutineScope.launch {
          for (retiredId in preferences[pendingDeletionsKey].orEmpty() - storageId) {
            deleteRetiredStorage(retiredId)
          }
        }
      }
  }

  override fun onExitScope() {
    startup = null
    sessionFlowOrNull = null
  }

  override suspend fun awaitReady() {
    checkNotNull(startup) { "The user session has not started." }.await()
  }

  override fun signOutAndWipeStorage(storageId: String) {
    appCoroutineScope.launch(mainDispatcher) {
      if (profileWipeState.value == ProfileWipeState.WIPING) {
        return@launch
      }
      try {
        replaceProfile(storageId)
      } finally {
        if (profileWipeState.value == ProfileWipeState.WIPING) {
          profileWipeState.value = ProfileWipeState.IDLE
        }
      }
    }
  }

  private suspend fun replaceProfile(storageId: String) {
    val sessions = sessionFlowOrNull ?: return
    val previous = sessions.value
    if (previous.storageId != storageId || previous.user.value.isGuest) {
      return
    }

    profileWipeState.value = ProfileWipeState.WIPING
    val appScope = checkNotNull(previous.scope.parent)
    val preferences =
      try {
        profilePreferences.edit {
          val retiredIds = it[pendingDeletionsKey].orEmpty() + storageId
          it[storageIdKey] = newStorageId(retiredIds)
          it[pendingDeletionsKey] = retiredIds
        }
      } catch (exception: IOException) {
        logger.w(exception) { "Could not save the replacement guest profile" }
        profileWipeState.value = ProfileWipeState.FAILED
        return
      }
    currentCoroutineContext().ensureActive()
    val replacement =
      appScope.buildUserSession(
        storageId = checkNotNull(preferences[storageIdKey]),
        restoreAccount = false,
      )
    sessions.value = replacement
    replacement.scope.register(
      replacement.scope.metroDependencyGraph<UserGraph>().userScopedInstances,
    )
    // Start teardown on the UI thread, then wait for it in the app coroutine scope.
    appCoroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
      deleteRetiredStorage(storageId = storageId, retiredScope = previous.scope)
    }
  }

  private suspend fun Scope.buildUserSession(
    storageId: String,
    restoreAccount: Boolean,
  ): UserSession {
    val graph = userGraphFactory.createUserGraph(storageId)
    val child =
      buildChild("user-$storageId") {
        addMetroDependencyGraph(graph)
        addCoroutineScopeScoped(graph.coroutineOwner)
      }
    val session = graph.userSessionImpl
    session.initialize(scope = child, restoreAccount = restoreAccount)
    return session
  }

  private fun newStorageId(excludedIds: Set<String>): String {
    var id: String
    do {
      id = Random.nextInt(from = 10_000, until = 100_000).toString()
    } while (id in excludedIds)
    return id
  }

  private suspend fun deleteRetiredStorage(storageId: String, retiredScope: Scope? = null) {
    try {
      retiredScope?.destroyAndWait()
      storageFactory.delete("user-$storageId")
      profilePreferences.edit {
        it[pendingDeletionsKey] = it[pendingDeletionsKey].orEmpty() - storageId
      }
    } catch (exception: CancellationException) {
      throw exception
    } catch (exception: Exception) {
      logger.w(exception) { "Could not delete retired user storage. It will be retried on launch." }
    }
  }

  private companion object {
    val storageIdKey = stringPreferencesKey("storage_id")
    val pendingDeletionsKey = stringSetPreferencesKey("pending_storage_deletions")
  }
}
