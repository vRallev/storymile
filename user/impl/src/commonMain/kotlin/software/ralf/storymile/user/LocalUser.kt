package software.ralf.storymile.user

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

internal class LocalUser(override val storageId: String) : User {
  override val isGuest: StateFlow<Boolean>
    field = MutableStateFlow(true)

  override val subscriptionTier: SubscriptionTier = SubscriptionTier.BASIC

  fun setSignedIn(signedIn: Boolean) {
    isGuest.value = !signedIn
  }
}
