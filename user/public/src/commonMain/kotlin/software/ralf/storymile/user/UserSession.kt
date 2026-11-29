package software.ralf.storymile.user

import kotlinx.coroutines.flow.StateFlow
import software.ralf.app.platform.scope.Scope

/** A loaded local profile, including a guest profile. */
interface UserSession {
  /** The scope for this session's services. [UserManager] owns its lifetime. */
  val scope: Scope

  /** The five-digit ID used to reopen this local profile. */
  val storageId: String

  /** The profile snapshot. Emits after a change is saved. */
  val user: StateFlow<User>

  /** Schedules a sign-in state change. Signing out resets the tier to [SubscriptionTier.BASIC]. */
  fun setSignedIn(signedIn: Boolean)

  /** Schedules a tier change. Guests keep [SubscriptionTier.BASIC]. */
  fun setSubscriptionTier(tier: SubscriptionTier)
}
