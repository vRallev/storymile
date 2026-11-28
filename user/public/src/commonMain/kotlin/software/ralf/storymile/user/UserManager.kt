package software.ralf.storymile.user

import kotlinx.coroutines.flow.StateFlow
import software.ralf.app.platform.scope.Scope

/** Owns the active user's child scope for the application lifetime. */
interface UserManager {
  /**
   * The active local profile's scope. Available after application startup and before teardown.
   *
   * Each scope represents one user with a fixed [User.storageId]. Inject `StateFlow<User>` in this
   * scope to observe the current snapshot, initially a guest. The flow emits a new [User] in the
   * same scope when [User.isGuest] or [User.subscriptionTier] changes.
   */
  val userScope: StateFlow<Scope>

  /** Waits for the local profile and its scope after application scope registration. */
  suspend fun awaitReady()

  /** Sets sign-in state for the active profile. Use after startup. */
  fun setSignedIn(signedIn: Boolean)

  /**
   * Updates the signed-in user's tier. A guest keeps [SubscriptionTier.BASIC]. Use after startup.
   */
  fun setSubscriptionTier(tier: SubscriptionTier)
}
