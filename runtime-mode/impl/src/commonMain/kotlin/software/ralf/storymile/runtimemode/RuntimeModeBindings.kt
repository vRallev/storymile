package software.ralf.storymile.runtimemode

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides

/** The active mode stays fixed until the app restarts. */
@ContributesTo(AppScope::class)
@BindingContainer
object RuntimeModeBindings {
  @Provides fun mode(controller: RuntimeModeController): RuntimeMode = controller.mode
}
