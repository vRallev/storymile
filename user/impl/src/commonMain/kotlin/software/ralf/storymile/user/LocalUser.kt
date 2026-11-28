package software.ralf.storymile.user

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal class LocalUser(override val storageId: String) : User {
  override var isGuest: Boolean by mutableStateOf(true)
  override val subscriptionTier: SubscriptionTier = SubscriptionTier.BASIC
}
