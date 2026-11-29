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

  /** Progress of replacing the active profile. The new session signals success. */
  val profileWipeState: StateFlow<ProfileWipeState>

  /**
   * Schedules replacement of the signed-in profile and permanent deletion of its data. Use after
   * startup and before teardown. Requests for a stale [storageId] or during replacement have no
   * effect. Observe [profileWipeState] for progress and errors.
   */
  fun signOutAndWipeStorage(storageId: String)

  /** Status of the active profile replacement. */
  enum class ProfileWipeState {
    /** No replacement is in progress. */
    IDLE,

    /** The app is saving and selecting a fresh guest profile. */
    WIPING,

    /** The replacement selection could not be saved. The active profile is still selected. */
    FAILED,
  }
}
