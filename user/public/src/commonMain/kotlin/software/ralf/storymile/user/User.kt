package software.ralf.storymile.user

/** The owner of user data. A guest user requires no account. */
interface User {
  /** The five-digit ID of the local profile. Signing in or out preserves this ID. */
  val storageId: String

  /** Whether this user uses the app without a signed-in account. */
  val isGuest: Boolean

  /** The active subscription tier. Guests always have [SubscriptionTier.BASIC]. */
  val subscriptionTier: SubscriptionTier
}
