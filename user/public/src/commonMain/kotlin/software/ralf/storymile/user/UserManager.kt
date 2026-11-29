package software.ralf.storymile.user

import kotlinx.coroutines.flow.StateFlow

/** Owns the active local profile session. */
interface UserManager {
  /**
   * The active session. Available after application startup and before teardown.
   *
   * Sign-in and tier changes emit through [UserSession.user] within the same session.
   * [signOutAndWipeStorage] replaces the active session with a fresh guest.
   */
  val userSession: StateFlow<UserSession>

  /**
   * Replaces the signed-in profile with a new guest and schedules permanent deletion of its data.
   * Use after startup and before teardown.
   *
   * Returns false if [storageId] is no longer the active signed-in profile or the replacement
   * selection could not be saved.
   */
  suspend fun signOutAndWipeStorage(storageId: String): Boolean
}
