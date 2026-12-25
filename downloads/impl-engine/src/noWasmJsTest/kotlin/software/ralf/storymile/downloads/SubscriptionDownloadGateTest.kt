package software.ralf.storymile.downloads

import app.cash.turbine.test
import assertk.assertThat
import assertk.assertions.isEqualTo
import kotlin.test.Test
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import software.ralf.storymile.downloads.DownloadGate.Access
import software.ralf.storymile.user.SubscriptionTier
import software.ralf.storymile.user.User

class SubscriptionDownloadGateTest {
  @Test
  fun `restored Plus access follows downgrades renewals and sign-out`() = runTest {
    val users = MutableStateFlow<User>(Profile(SubscriptionTier.PLUS))
    val gate: DownloadGate = SubscriptionDownloadGate(users = users, scope = backgroundScope)

    assertThat(gate.access.value).isEqualTo(Access.ENABLED)
    gate.access.test {
      assertThat(awaitItem()).isEqualTo(Access.ENABLED)
      users.value = Profile(SubscriptionTier.BASIC)
      assertThat(awaitItem()).isEqualTo(Access.LOCKED)
      users.value = Profile(SubscriptionTier.PLUS)
      assertThat(awaitItem()).isEqualTo(Access.ENABLED)
      users.value = Profile(subscriptionTier = SubscriptionTier.BASIC, isGuest = true)
      assertThat(awaitItem()).isEqualTo(Access.LOCKED)
    }
  }

  private class Profile(
    override val subscriptionTier: SubscriptionTier,
    override val isGuest: Boolean = false,
  ) : User
}
