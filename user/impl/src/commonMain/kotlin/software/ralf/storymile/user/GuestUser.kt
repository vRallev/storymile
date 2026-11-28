package software.ralf.storymile.user

internal data class GuestUser(
  override val storageId: String,
  val namespace: String,
) : User {
  override val isGuest: Boolean = true
  override val subscriptionTier: SubscriptionTier = SubscriptionTier.BASIC
}
