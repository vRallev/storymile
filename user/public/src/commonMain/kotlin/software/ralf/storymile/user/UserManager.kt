package software.ralf.storymile.user

import kotlinx.coroutines.flow.StateFlow
import software.ralf.app.platform.scope.Scope

/** Owns the active user's child scope for the application lifetime. */
interface UserManager {
  /**
   * The active local profile's scope. Available after application startup and before teardown.
   * Inject `StateFlow<User>` in this scope to observe the current user, initially a guest.
   */
  val userScope: StateFlow<Scope>

  /** Waits for the local profile and its scope after application scope registration. */
  suspend fun awaitReady()

  /** Changes simulated sign-in state for the current app session. Use after startup. */
  fun setFakeSignedIn(signedIn: Boolean)

  /**
   * Updates the signed-in user's tier. A guest keeps [SubscriptionTier.BASIC]. Use after startup.
   */
  fun setSubscriptionTier(tier: SubscriptionTier)
}
