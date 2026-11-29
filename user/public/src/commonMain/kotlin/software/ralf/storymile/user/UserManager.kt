package software.ralf.storymile.user

import kotlinx.coroutines.flow.StateFlow
import software.ralf.app.platform.scope.Scope

/** Owns the active user's child scope for the application lifetime. */
interface UserManager {
  /**
   * The active local profile's scope. Available after application startup and before teardown.
   *
   * Each scope represents one user with a fixed [User.storageId]. Inject `StateFlow<User>` in this
   * scope to observe the saved snapshot. A new profile starts as a guest. The flow emits a new
   * [User] in the same scope after a change to [User.isGuest] or [User.subscriptionTier] is saved.
   */
  val userScope: StateFlow<Scope>

  /** Waits for the local profile and its scope after application scope registration. */
  suspend fun awaitReady()

  /** Schedules a sign-in state change for the active profile. Use after startup. */
  fun setSignedIn(signedIn: Boolean)

  /** Schedules a tier change for the signed-in user. Guests use [SubscriptionTier.BASIC]. */
  fun setSubscriptionTier(tier: SubscriptionTier)
}
