package software.ralf.storymile.user

import software.ralf.app.platform.scope.Scope

/** The user session available to the application. */
sealed interface UserSessionState {
  /** The app has no active user scope yet. */
  data object Starting : UserSessionState

  /** The identity and scope available to the application. */
  data class Active(
    /** The current identity. */
    val user: User,
    /** The scope that owns this user's storage and services. */
    val scope: Scope,
  ) : UserSessionState
}
