package software.ralf.storymile.login

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import kotlin.test.Test
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import software.ralf.app.platform.presenter.compose.test
import software.ralf.app.platform.scope.Scope
import software.ralf.storymile.login.SignOutPresenter.Status
import software.ralf.storymile.user.SubscriptionTier
import software.ralf.storymile.user.UserManager
import software.ralf.storymile.user.UserManager.ProfileWipeState

class SignOutPresenterImplTest {
  @Test
  fun `a failed deletion can be dismissed and reopened for confirmation`() = runTest {
    val userManager = FakeUserManager()
    val presenter: SignOutPresenter = SignOutPresenterImpl(userManager)

    presenter.test(this, "12345") {
      awaitItem().onRequest()
      val confirmation = checkNotNull(awaitItem().dialog)
      assertThat(confirmation.status).isEqualTo(Status.CONFIRM)

      confirmation.onDeleteData()
      val pending = checkNotNull(awaitItem().dialog)
      assertThat(pending.status).isEqualTo(Status.WIPING)

      userManager.failWipe()
      val failure = checkNotNull(awaitItem().dialog)
      assertThat(failure.status).isEqualTo(Status.FAILED)
      assertThat(userManager.requestedStorageId).isEqualTo("12345")

      failure.onDismiss()
      val dismissed = awaitItem()
      assertThat(dismissed.dialog).isNull()

      dismissed.onRequest()
      val reopened = checkNotNull(awaitItem().dialog)
      assertThat(reopened.status).isEqualTo(Status.CONFIRM)
    }
  }

  private class FakeUserManager : UserManager {
    override val profileWipeState: StateFlow<ProfileWipeState>
      field = MutableStateFlow(ProfileWipeState.IDLE)
    var requestedStorageId: String? = null
      private set

    override val userScope: StateFlow<Scope>
      get() = error("No user scope is needed to confirm sign-out")

    override fun setSignedIn(signedIn: Boolean) = Unit

    override fun setSubscriptionTier(tier: SubscriptionTier) = Unit

    override fun signOutAndWipeStorage(storageId: String) {
      requestedStorageId = storageId
      profileWipeState.value = ProfileWipeState.WIPING
    }

    fun failWipe() {
      profileWipeState.value = ProfileWipeState.FAILED
    }
  }
}
