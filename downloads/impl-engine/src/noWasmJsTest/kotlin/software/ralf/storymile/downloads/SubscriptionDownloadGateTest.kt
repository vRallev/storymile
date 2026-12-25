package software.ralf.storymile.downloads

import app.cash.turbine.test
import assertk.assertThat
import assertk.assertions.isEqualTo
import kotlin.test.Test
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import software.ralf.app.platform.scope.Scope
import software.ralf.storymile.downloads.DownloadGate.Access
import software.ralf.storymile.user.SubscriptionTier
import software.ralf.storymile.user.User
import software.ralf.storymile.user.UserSession

class SubscriptionDownloadGateTest {
  @Test
  fun `restored Plus access follows downgrades renewals and sign-out`() = runTest {
    val session = FakeUserSession()
    val gate: DownloadGate = SubscriptionDownloadGate(session = session, scope = backgroundScope)

    assertThat(gate.access.value).isEqualTo(Access.ENABLED)
    gate.access.test {
      assertThat(awaitItem()).isEqualTo(Access.ENABLED)
      session.setSubscriptionTier(SubscriptionTier.BASIC)
      assertThat(awaitItem()).isEqualTo(Access.LOCKED)
      session.setSubscriptionTier(SubscriptionTier.PLUS)
      assertThat(awaitItem()).isEqualTo(Access.ENABLED)
      session.setSignedIn(false)
      assertThat(awaitItem()).isEqualTo(Access.LOCKED)
    }
  }

  private class FakeUserSession : UserSession {
    override val user: StateFlow<User>
      field = MutableStateFlow<User>(Profile(SubscriptionTier.PLUS))
    override val storageId = "12345"
    override val scope: Scope
      get() = error("The gate only observes the user.")

    override fun setSubscriptionTier(tier: SubscriptionTier) {
      user.value = Profile(tier)
    }

    override fun setSignedIn(signedIn: Boolean) {
      user.value = Profile(subscriptionTier = SubscriptionTier.BASIC, isGuest = !signedIn)
    }
  }

  private class Profile(
    override val subscriptionTier: SubscriptionTier,
    override val isGuest: Boolean = false,
  ) : User
}
