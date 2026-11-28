package software.ralf.storymile.user

import software.ralf.app.platform.scope.Scope

/** The user session available to the application. */
sealed interface UserSessionState {
  /** The app has no active user scope yet. */
  data object Starting : UserSessionState

  /** The previous scope has been withdrawn while its storage is replaced. */
  data object Wiping : UserSessionState

  /** The identity and scope available to the application. */
  data class Active(
    /** The current identity. */
    val user: User,
    /** The scope that owns this user's storage and services. */
    val scope: Scope,
    /** The status of the last account action. */
    val operation: Operation = Operation.IDLE,
  ) : UserSessionState

  /** The status of an account action. */
  enum class Operation {
    /** The session is ready for an action. */
    IDLE,
    /** Fake sign-in is in progress. */
    SIGNING_IN,
    /** Fake sign-out is in progress. */
    SIGNING_OUT,
    /** The action failed and the session is available for a retry. */
    FAILED,
  }
}
