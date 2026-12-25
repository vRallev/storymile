package software.ralf.storymile.downloads

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import software.ralf.storymile.downloads.DownloadGate.Access
import software.ralf.storymile.user.SubscriptionTier
import software.ralf.storymile.user.User
import software.ralf.storymile.user.UserScope
import software.ralf.storymile.user.UserSession

/** Tracks tier changes and sign-out within the same local profile. */
@SingleIn(UserScope::class)
@ContributesBinding(UserScope::class)
class SubscriptionDownloadGate internal constructor(users: StateFlow<User>, scope: CoroutineScope) :
  DownloadGate {
  // A restored Plus profile can start work before the first collector runs.
  override val access: StateFlow<Access> =
    users
      .map { it.downloadAccess() }
      .stateIn(scope, SharingStarted.Eagerly, users.value.downloadAccess())

  @Inject
  constructor(
    session: UserSession,
    @ForScope(UserScope::class) scope: CoroutineScope,
  ) : this(users = session.user, scope = scope)

  private fun User.downloadAccess(): Access =
    when (subscriptionTier) {
      SubscriptionTier.BASIC -> Access.LOCKED
      SubscriptionTier.PLUS -> Access.ENABLED
    }
}
