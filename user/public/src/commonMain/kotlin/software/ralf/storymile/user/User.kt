package software.ralf.storymile.user

/**
 * The owner of user data. An injected user reflects identity updates within its scope. Observe
 * [UserManager.state] to react to changes.
 */
interface User {
  /** Stable local storage identity. It stays the same when the user keeps their data. */
  val storageId: String

  /** Whether this user uses the app without a signed-in account. */
  val isGuest: Boolean

  /** The active subscription tier. Guests always have [SubscriptionTier.BASIC]. */
  val subscriptionTier: SubscriptionTier
}
