package software.ralf.storymile

import software.ralf.storymile.user.UserManager
import software.ralf.storymile.user.UserSessionState

internal val UserManager.activeSession: UserSessionState.Active
  get() = state.value as UserSessionState.Active
