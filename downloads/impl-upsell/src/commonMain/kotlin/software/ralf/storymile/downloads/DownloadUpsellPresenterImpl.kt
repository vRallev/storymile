package software.ralf.storymile.downloads

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import software.ralf.app.platform.presenter.BaseModel
import software.ralf.storymile.downloads.DownloadGate.Access
import software.ralf.storymile.user.SubscriptionTier
import software.ralf.storymile.user.UserScope
import software.ralf.storymile.user.UserSession

/** Keeps the offer open through sign-in and closes it when download access changes. */
@Inject
@ContributesBinding(UserScope::class)
class DownloadUpsellPresenterImpl(
  private val gate: DownloadGate,
  private val session: UserSession,
) : DownloadUpsellPresenter {
  @Composable
  override fun present(input: Unit): Model {
    val access by gate.access.collectAsState()
    // Do not reopen a previous offer if the listener signs out after trying Plus.
    var requested by remember(access) { mutableStateOf(false) }
    val open = remember(access) { { requested = gate.access.value == Access.LOCKED } }
    if (!requested) {
      return Model(onRequest = open, overlay = null)
    }

    val user by session.user.collectAsState()
    val guest = user.isGuest
    return Model(
      onRequest = open,
      overlay =
        Offer(
          isGuest = guest,
          onContinue = {
            // Use the same local preview as Settings. Sign-in alone never enables downloads.
            if (guest) {
              session.setSignedIn(signedIn = true)
            } else {
              session.setSubscriptionTier(SubscriptionTier.PLUS)
            }
          },
          onDismiss = { requested = false },
        ),
    )
  }

  /** Only the offer renderer needs the account step and its actions. */
  data class Model(override val onRequest: () -> Unit, override val overlay: Offer?) :
    DownloadUpsellPresenter.Model

  /** Guests must sign in before the separate subscription action is available. */
  data class Offer(
    val isGuest: Boolean,
    val onContinue: () -> Unit,
    val onDismiss: () -> Unit,
  ) : BaseModel
}
