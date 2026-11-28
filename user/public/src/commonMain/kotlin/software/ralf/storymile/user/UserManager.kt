package software.ralf.storymile.user

import kotlinx.coroutines.flow.StateFlow

/** Owns the active user's scope for the application lifetime. */
interface UserManager {
  /** The current session and its readiness. */
  val state: StateFlow<UserSessionState>

  /** Waits for startup to load the saved identity and start its scope. */
  suspend fun awaitReady()
}
