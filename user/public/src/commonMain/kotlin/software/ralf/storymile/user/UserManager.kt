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
   * [signOutAndWipeStorage] replaces that scope with a new guest scope.
   */
  val userScope: StateFlow<Scope>

  /** Schedules a sign-in state change for the active profile. Use after startup. */
  fun setSignedIn(signedIn: Boolean)

  /**
   * Replaces the signed-in profile with a new guest and schedules permanent deletion of its data.
   * Use after startup and before teardown.
   *
   * Returns false if [storageId] is no longer the active signed-in profile or the replacement
   * selection could not be saved.
   */
  suspend fun signOutAndWipeStorage(storageId: String): Boolean

  /** Schedules a tier change for the signed-in user. Guests use [SubscriptionTier.BASIC]. */
  fun setSubscriptionTier(tier: SubscriptionTier)
}
