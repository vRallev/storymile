package software.ralf.storymile

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.StateFlow
import software.ralf.app.platform.scope.di.metro.metroDependencyGraph
import software.ralf.storymile.templates.AppTemplate
import software.ralf.storymile.util.rootScopeProvider

/** Retains the shared template stream across Android configuration changes. */
class MainActivityViewModel(application: Application) : AndroidViewModel(application) {
  /** Retain a tap even if Android recreates the activity during startup. */
  internal val deepLinks = AndroidDeepLinks()

  private val templateProvider = lazy {
    // KmpApplication.Content has awaited startup. Deliver the link before the first template.
    val scope = application.rootScopeProvider().rootScope
    deepLinks.attach(scope.metroDependencyGraph<AppGraph>().deepLinks)
    TemplateProvider.create(scope)
  }

  /** Read inside [KmpApplication.Content] after startup. */
  val templates: StateFlow<AppTemplate>
    get() = templateProvider.value.templates

  override fun onCleared() {
    if (templateProvider.isInitialized()) {
      templateProvider.value.cancel()
    }
  }
}
