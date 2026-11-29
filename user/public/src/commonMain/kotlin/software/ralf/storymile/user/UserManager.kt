package software.ralf.storymile.user

import kotlinx.coroutines.flow.StateFlow

/** Owns the active local profile session. */
interface UserManager {
  /**
   * The active session. Available after application startup and before teardown.
   *
   * Sign-in and tier changes emit through [UserSession.user] within the same session.
   */
  val userSession: StateFlow<UserSession>
}
