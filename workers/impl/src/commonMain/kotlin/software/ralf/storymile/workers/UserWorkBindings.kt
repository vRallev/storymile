package software.ralf.storymile.workers

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.job
import software.ralf.storymile.user.UserScope
import software.ralf.storymile.user.UserSession

/** Bind a scheduler to one local profile. */
@BindingContainer
@ContributesTo(UserScope::class)
interface UserWorkBindings {
  companion object {
    @Provides
    @SingleIn(UserScope::class)
    @ForScope(UserScope::class)
    fun scheduler(
      backend: WorkBackend,
      @ForScope(AppScope::class) app: CoroutineScope,
      @ForScope(UserScope::class) owner: CoroutineScope,
      session: UserSession,
    ): WorkScheduler {
      // The app scope can still cancel pending jobs after the profile scope is gone.
      val scheduler = ScopedWorkScheduler(session.storageId, app, backend)
      owner.coroutineContext.job.invokeOnCompletion { scheduler.close() }
      return scheduler
    }
  }
}
