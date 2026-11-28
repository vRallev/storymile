package software.ralf.storymile.user

import kotlinx.coroutines.flow.StateFlow

/** Owns the active user's scope for the application lifetime. */
interface UserManager {
  /** The current session and its readiness. */
  val state: StateFlow<UserSessionState>

  /** Waits for startup to load the saved identity and start its scope. */
  suspend fun awaitReady()

  /** Starts fake sign-in and keeps the current user's data. */
  fun signIn()

  /** Starts fake sign-out. Unless [keepData] is true, it keeps only user preferences. */
  fun signOut(keepData: Boolean)
}
