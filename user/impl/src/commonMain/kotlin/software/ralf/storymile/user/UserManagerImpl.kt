package software.ralf.storymile.user

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlin.random.Random
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.Scoped
import software.ralf.app.platform.scope.coroutine.addCoroutineScopeScoped
import software.ralf.app.platform.scope.coroutine.coroutineScope
import software.ralf.app.platform.scope.di.metro.addMetroDependencyGraph
import software.ralf.app.platform.scope.register
import software.ralf.storymile.launchanimation.LaunchBlocker
import software.ralf.storymile.storage.Storage

@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<UserManager>())
@ContributesIntoSet(AppScope::class, binding = binding<@ForScope(AppScope::class) Scoped>())
@ContributesIntoSet(AppScope::class, binding = binding<LaunchBlocker>())
class UserManagerImpl(
  private val userGraphFactory: UserGraph.Factory,
  @ForScope(AppScope::class) private val appStorage: Storage,
) : UserManager, Scoped, LaunchBlocker {
  private var startup: Deferred<Unit>? = null
  private var sessionFlowOrNull: StateFlow<UserSession>? = null

  override val userSession: StateFlow<UserSession>
    get() = checkNotNull(sessionFlowOrNull) { "The user session is not active." }

  override fun onEnterScope(scope: Scope) {
    startup =
      scope.coroutineScope().async {
        val preferences =
          appStorage.preferences("user_profile").edit {
            if (it[storageIdKey] == null) {
              it[storageIdKey] = Random.nextInt(from = 10_000, until = 100_000).toString()
            }
          }
        ensureActive()
        val storageId = checkNotNull(preferences[storageIdKey])
        val graph = userGraphFactory.createUserGraph(storageId)
        val child =
          scope.buildChild("user-$storageId") {
            addMetroDependencyGraph(graph)
            addCoroutineScopeScoped(graph.coroutineOwner)
          }

        val session = graph.userSessionImpl
        session.initialize(child)
        ensureActive()
        sessionFlowOrNull = MutableStateFlow(session)
        child.register(graph.userScopedInstances)
      }
  }

  override fun onExitScope() {
    startup = null
    sessionFlowOrNull = null
  }

  override suspend fun awaitReady() {
    checkNotNull(startup) { "The user session has not started." }.await()
  }

  private companion object {
    val storageIdKey = stringPreferencesKey("storage_id")
  }
}
