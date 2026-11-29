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

  /** Progress of replacing the active profile. The new scope signals success. */
  val profileWipeState: StateFlow<ProfileWipeState>

  /** Schedules a sign-in state change for the active profile. Use after startup. */
  fun setSignedIn(signedIn: Boolean)

  /** Schedules a tier change for the signed-in user. Guests use [SubscriptionTier.BASIC]. */
  fun setSubscriptionTier(tier: SubscriptionTier)

  /**
   * Schedules replacement of the signed-in profile and permanent deletion of its data. Use after
   * startup and before teardown. Requests for a stale [storageId] or during replacement have no
   * effect. Observe [profileWipeState] for progress and errors.
   */
  fun signOutAndWipeStorage(storageId: String)

  /** Status of the active profile replacement. */
  enum class ProfileWipeState {
    /** No replacement is in progress. */
    IDLE,

    /** The app is saving and selecting a fresh guest profile. */
    WIPING,

    /** The replacement selection could not be saved. The active profile is still selected. */
    FAILED,
  }
}
