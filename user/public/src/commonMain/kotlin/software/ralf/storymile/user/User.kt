package software.ralf.storymile.user

/** An immutable snapshot of the current user of a local profile. */
interface User {
  /** Whether this user uses the app without a signed-in account. */
  val isGuest: Boolean

  /** The active subscription tier. Guests always have [SubscriptionTier.BASIC]. */
  val subscriptionTier: SubscriptionTier
}
