package software.ralf.storymile

import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.withTimeoutOrNull
import software.ralf.app.platform.scope.di.metro.metroDependencyGraph
import software.ralf.storymile.downloads.IosBackgroundDownloads

/** A system relaunch for a completed download can occur without composing the first frame. */
@Suppress("unused")
@Throws(Exception::class)
suspend fun handleDownloadEvents(kmpApplication: KmpApplication, identifier: String) {
  // Always return control to UIKit, even if startup is waiting for unavailable storage.
  withTimeoutOrNull(20.seconds) {
    kmpApplication.awaitReady()
    val manager = kmpApplication.rootScope.metroDependencyGraph<AppGraph>().userManager
    val scope = manager.userSession.value.scope
    scope
      .metroDependencyGraph<IosBackgroundDownloads.Graph>()
      .backgroundDownloads
      .awaitEvents(identifier)
  }
}
