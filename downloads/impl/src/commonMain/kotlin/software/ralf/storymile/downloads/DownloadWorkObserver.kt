package software.ralf.storymile.downloads

import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import software.ralf.app.platform.inject.metro.ContributesScoped
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.Scoped
import software.ralf.app.platform.scope.coroutine.launch
import software.ralf.storymile.user.UserScope
import software.ralf.storymile.workers.WorkKey
import software.ralf.storymile.workers.WorkRequest
import software.ralf.storymile.workers.WorkScheduler

/** Keep a single background job for this profile while it has eligible transfers. */
@SingleIn(UserScope::class)
@ContributesScoped(UserScope::class)
class DownloadWorkObserver(
  private val downloads: DownloadWorkState,
  @ForScope(UserScope::class) private val scheduler: WorkScheduler,
) : Scoped {
  private val key = WorkKey(DownloadWorker.KEY)

  override fun onEnterScope(scope: Scope) {
    scope.launch {
      var previous: DownloadWork? = null
      downloads.state
        .filterNotNull()
        // Transferring bytes changes the notification, never the job.
        .map { it.copy(progress = null) }
        .distinctUntilChanged()
        .collect { current ->
          val request = current.request
          if (request == null) {
            scheduler.cancel(key)
          } else {
            scheduler.schedule(
              WorkRequest(
                key = key,
                network =
                  if (request.wifiOnly) WorkRequest.Network.WIFI else WorkRequest.Network.CONNECTED,
                expedited = current.isNewManualRequest(previous),
              ),
            )
          }
          previous = current
        }
    }
  }
}
