package software.ralf.storymile.workers

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope

/** Bind a scheduler to the application. */
@BindingContainer
@ContributesTo(AppScope::class)
interface AppWorkBindings {
  companion object {
    @Provides
    @SingleIn(AppScope::class)
    @ForScope(AppScope::class)
    fun scheduler(
      backend: WorkBackend,
      @ForScope(AppScope::class) app: CoroutineScope,
    ): WorkScheduler = ScopedWorkScheduler(null, app, backend)
  }
}
