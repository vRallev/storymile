package software.ralf.storymile.user

import kotlinx.serialization.Serializable

@Serializable
internal data class PersistedUser(
  val signedIn: Boolean,
  val subscriptionTier: SubscriptionTier = SubscriptionTier.BASIC,
)
