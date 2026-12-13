package software.ralf.storymile.util

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import kotlin.time.Clock

/** Provides the system wall clock to the app and its child scopes. */
@ContributesTo(AppScope::class)
@BindingContainer
object ClockBindings {
  @Provides fun provideClock(): Clock = Clock.System
}
