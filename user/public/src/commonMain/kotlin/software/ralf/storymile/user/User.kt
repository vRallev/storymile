package software.ralf.storymile.user

/** A snapshot of the current user of a local profile. */
data class User(
  /** The five-digit ID of the local profile. Signing in or out preserves this ID. */
  val storageId: String,
  /** Whether this user uses the app without a signed-in account. */
  val isGuest: Boolean,
  /** The active subscription tier. Guests always have [SubscriptionTier.BASIC]. */
  val subscriptionTier: SubscriptionTier = SubscriptionTier.BASIC,
) {
  init {
    require(!isGuest || subscriptionTier == SubscriptionTier.BASIC) { "Guests must use Basic." }
  }
}
