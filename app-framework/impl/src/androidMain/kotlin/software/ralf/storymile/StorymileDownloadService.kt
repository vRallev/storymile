package software.ralf.storymile

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import software.ralf.app.platform.scope.di.metro.metroDependencyGraph
import software.ralf.storymile.downloads.AndroidDownloadService
import software.ralf.storymile.user.UserSession

/** A persisted download job can start the process before any activity exists. */
class StorymileDownloadService : AndroidDownloadService() {
  override suspend fun activeSession(): UserSession {
    val app = (application as KmpApplication.Provider).kmpApplication
    app.awaitReady()
    return app.rootScope.metroDependencyGraph<AppGraph>().userManager.userSession.value
  }

  /** Android requires a concrete service component when a job is scheduled. */
  @ContributesBinding(AppScope::class)
  class Component : AndroidDownloadService.Component {
    override val service = StorymileDownloadService::class.java
  }
}
