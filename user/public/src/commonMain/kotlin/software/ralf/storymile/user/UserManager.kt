package software.ralf.storymile.user

import kotlinx.coroutines.flow.StateFlow
import software.ralf.app.platform.scope.Scope

/** Owns the active user's child scope for the application lifetime. */
interface UserManager {
  /**
   * The active user's scope, initially for a guest user. Available after application startup and
   * before teardown starts. Obtain [User] from the scope's Metro graph.
   */
  val userScope: StateFlow<Scope>

  /** Waits for the local profile and its scope after application scope registration. */
  suspend fun awaitReady()

  /** Changes simulated sign-in state for the current app session. Use after startup. */
  fun setFakeSignedIn(signedIn: Boolean)
}
