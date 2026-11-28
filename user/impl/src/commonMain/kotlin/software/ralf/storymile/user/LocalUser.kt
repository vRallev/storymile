package software.ralf.storymile.user

internal data class LocalUser(
  override val storageId: String,
  override val isGuest: Boolean,
  override val subscriptionTier: SubscriptionTier,
) : User {
  init {
    require(!isGuest || subscriptionTier == SubscriptionTier.BASIC) { "Guests must use Basic." }
  }
}
