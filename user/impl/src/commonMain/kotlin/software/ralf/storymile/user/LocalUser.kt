package software.ralf.storymile.user

internal data class LocalUser(
  override val storageId: String,
  val namespace: String,
  override val isGuest: Boolean = true,
) : User {
  override val subscriptionTier: SubscriptionTier = SubscriptionTier.BASIC
}
