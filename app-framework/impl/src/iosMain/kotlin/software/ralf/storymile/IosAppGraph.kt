package software.ralf.storymile

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.createGraphFactory
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.withTimeoutOrNull
import platform.UIKit.UIApplication
import software.ralf.app.platform.scope.RootScopeProvider
import software.ralf.app.platform.scope.di.metro.metroDependencyGraph
import software.ralf.storymile.downloads.IosBackgroundDownloads

/** Final iOS graph, including dependencies supplied by UIKit. */
@DependencyGraph(AppScope::class)
interface IosAppGraph {
  /** Factory for the iOS application graph. */
  @DependencyGraph.Factory
  fun interface Factory {
    /** Creates a graph with UIKit and root-scope dependencies. */
    fun create(
      @Provides uiApplication: UIApplication,
      @Provides rootScopeProvider: RootScopeProvider,
    ): IosAppGraph
  }
}

/** Called from Swift to retain the application before creating the production iOS graph. */
@Suppress("unused")
fun createIosApplication(application: UIApplication): KmpApplication {
  return KmpApplication {
    createGraphFactory<IosAppGraph.Factory>().create(application, it)
  }
}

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
