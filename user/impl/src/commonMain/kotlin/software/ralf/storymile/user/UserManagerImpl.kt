package software.ralf.storymile.user

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.SingleIn
import kotlin.random.Random
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import software.ralf.app.platform.inject.metro.ContributesScoped
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.Scoped
import software.ralf.app.platform.scope.coroutine.addCoroutineScopeScoped
import software.ralf.app.platform.scope.coroutine.coroutineScope
import software.ralf.app.platform.scope.di.metro.addMetroDependencyGraph
import software.ralf.app.platform.scope.register
import software.ralf.storymile.storage.Storage

@SingleIn(AppScope::class)
@ContributesScoped(AppScope::class)
class UserManagerImpl(
  private val userGraphFactory: UserGraph.Factory,
  @ForScope(AppScope::class) private val appStorage: Storage,
) : UserManager, Scoped {
  private var startup: Deferred<Unit>? = null
  private var activeUser: MutableStateFlow<User>? = null
  private var scopeFlowOrNull: StateFlow<Scope>? = null

  override val userScope: StateFlow<Scope>
    get() = checkNotNull(scopeFlowOrNull) { "The user scope is not active." }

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
        val user = MutableStateFlow(User(storageId = storageId, isGuest = true))
        val graph =
          userGraphFactory.createUserGraph(storageId = storageId, user = user.asStateFlow())
        val child =
          scope.buildChild("user-$storageId") {
            addMetroDependencyGraph(graph)
            addCoroutineScopeScoped(graph.coroutineOwner)
          }

        activeUser = user
        scopeFlowOrNull = MutableStateFlow(child)
        child.register(graph.userScopedInstances)
      }
  }

  override fun onExitScope() {
    startup = null
    activeUser = null
    scopeFlowOrNull = null
  }

  override suspend fun awaitReady() {
    checkNotNull(startup) { "The user scope has not started." }.await()
  }

  override fun setFakeSignedIn(signedIn: Boolean) {
    checkNotNull(activeUser) { "The user scope is not active." }
      .update { user ->
        if (signedIn) {
          user.copy(isGuest = false)
        } else {
          user.copy(isGuest = true, subscriptionTier = SubscriptionTier.BASIC)
        }
      }
  }

  override fun setSubscriptionTier(tier: SubscriptionTier) {
    checkNotNull(activeUser) { "The user scope is not active." }
      .update { user ->
        if (user.isGuest) user else user.copy(subscriptionTier = tier)
      }
  }

  private companion object {
    val storageIdKey = stringPreferencesKey("storage_id")
  }
}
