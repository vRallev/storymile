package software.ralf.storymile.util

import software.ralf.app.platform.scope.RootScopeProvider
import software.ralf.app.platform.scope.Scope

/** Starts the app for platform callbacks that can arrive before a UI host exists. */
interface ReadyRootScopeProvider : RootScopeProvider {
  /** Wait for startup, including restoration of the active profile. */
  suspend fun awaitRootScope(): Scope
}
