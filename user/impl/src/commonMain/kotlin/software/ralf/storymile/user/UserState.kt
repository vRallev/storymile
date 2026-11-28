package software.ralf.storymile.user

import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

@Inject
@SingleIn(UserScope::class)
class UserState(@ForScope(UserScope::class) storageId: String) {
  private val currentUser =
    MutableStateFlow(
      LocalUser(storageId = storageId, isGuest = true, subscriptionTier = SubscriptionTier.BASIC),
    )
  val user: StateFlow<User> = currentUser.asStateFlow()

  internal fun setSignedIn(signedIn: Boolean) {
    currentUser.update { user ->
      if (signedIn) {
        user.copy(isGuest = false)
      } else {
        user.copy(isGuest = true, subscriptionTier = SubscriptionTier.BASIC)
      }
    }
  }

  internal fun setSubscriptionTier(tier: SubscriptionTier) {
    currentUser.update { user ->
      if (user.isGuest) user else user.copy(subscriptionTier = tier)
    }
  }

  @BindingContainer
  @ContributesTo(UserScope::class)
  object Bindings {
    @Provides fun user(state: UserState): StateFlow<User> = state.user
  }
}
