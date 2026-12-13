package software.ralf.storymile.login

import assertk.assertThat
import assertk.assertions.isEqualTo
import kotlin.test.Test
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import software.ralf.app.platform.presenter.compose.test
import software.ralf.app.platform.scope.Scope
import software.ralf.storymile.login.SignOutPresenter.Dialog
import software.ralf.storymile.login.SignOutPresenter.Idle
import software.ralf.storymile.login.SignOutPresenter.Status
import software.ralf.storymile.user.SubscriptionTier
import software.ralf.storymile.user.User
import software.ralf.storymile.user.UserManager
import software.ralf.storymile.user.UserManager.ProfileWipeState
import software.ralf.storymile.user.UserSession

class SignOutPresenterImplTest {
  @Test
  fun `a failed deletion can be dismissed and reopened for confirmation`() = runTest {
    val userManager = FakeUserManager()
    val userSession = FakeUserSession()
    val presenter: SignOutPresenter =
      SignOutPresenterImpl(userManager = userManager, userSession = userSession)

    presenter.test(this, userSession.storageId) {
      val idle = awaitItem() as Idle
      idle.onRequest()
      val confirmation = awaitItem() as Dialog
      assertThat(confirmation.status).isEqualTo(Status.CONFIRM)

      confirmation.onDeleteData()
      val pending = awaitItem() as Dialog
      assertThat(pending.status).isEqualTo(Status.WIPING)

      userManager.failWipe()
      val failure = awaitItem() as Dialog
      assertThat(failure.status).isEqualTo(Status.FAILED)
      assertThat(userManager.requestedStorageId).isEqualTo("12345")

      failure.onDismiss()
      val dismissed = awaitItem() as Idle
      dismissed.onRequest()
      val reopened = awaitItem() as Dialog
      assertThat(reopened.status).isEqualTo(Status.CONFIRM)
    }
  }

  private class FakeUserManager : UserManager {
    override val profileWipeState: StateFlow<ProfileWipeState>
      field = MutableStateFlow(ProfileWipeState.IDLE)
    var requestedStorageId: String? = null
      private set

    override val userSession: StateFlow<UserSession>
      get() = error("No active session lookup is needed to confirm sign-out")

    override fun signOutAndWipeStorage(storageId: String) {
      requestedStorageId = storageId
      profileWipeState.value = ProfileWipeState.WIPING
    }

    fun failWipe() {
      profileWipeState.value = ProfileWipeState.FAILED
    }
  }

  private class FakeUserSession : UserSession {
    override val storageId = "12345"
    override val scope: Scope
      get() = error("No user scope is needed to confirm sign-out")

    override val user: StateFlow<User>
      get() = error("No account state is needed to confirm sign-out")

    override fun setSignedIn(signedIn: Boolean) = Unit

    override fun setSubscriptionTier(tier: SubscriptionTier) = Unit
  }
}
