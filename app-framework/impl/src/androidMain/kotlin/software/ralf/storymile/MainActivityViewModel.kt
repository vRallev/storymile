package software.ralf.storymile

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import kotlinx.coroutines.flow.StateFlow
import software.ralf.app.platform.presenter.compose.ComposePresenterScopeFactory
import software.ralf.app.platform.presenter.compose.launchComposePresenter
import software.ralf.app.platform.scope.di.metro.metroDependencyGraph
import software.ralf.storymile.util.rootScopeProvider

/** Retain the Android presentation across activity recreation without retaining the activity. */
class MainActivityViewModel(application: Application) : AndroidViewModel(application) {
  private val graph = application.rootScopeProvider().rootScope.metroDependencyGraph<Graph>()
  private val scope = graph.presenterScopeFactory.createComposePresenterScope()

  /** The shared application and the Android system dialog host share a single presentation. */
  val model: StateFlow<AndroidRootPresenter.Model> =
    scope.launchComposePresenter(presenter = graph.androidRootPresenter, input = Unit).model

  override fun onCleared() {
    scope.cancel()
  }

  /** App dependencies used to start a presentation for this host. */
  @ContributesTo(AppScope::class)
  interface Graph {
    val androidRootPresenter: AndroidRootPresenter
    val presenterScopeFactory: ComposePresenterScopeFactory
  }
}
