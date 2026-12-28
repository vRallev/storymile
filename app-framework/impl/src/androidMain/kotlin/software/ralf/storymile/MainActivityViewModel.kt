package software.ralf.storymile

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.di.metro.metroDependencyGraph
import software.ralf.storymile.deeplinks.DeepLink
import software.ralf.storymile.templates.AppTemplate
import software.ralf.storymile.util.ReadyRootScopeProvider

/** Retains the shared template stream across Android configuration changes. */
class MainActivityViewModel(application: Application) : AndroidViewModel(application) {
  private val app = application as ReadyRootScopeProvider
  private var pendingLink: DeepLink? = null

  private val templateProvider = lazy {
    // Content has awaited startup. A newer tap may still be waiting to resume on the main thread.
    val scope = app.rootScope
    deliverPendingLink(scope)
    TemplateProvider.create(scope)
  }

  /** Read inside [KmpApplication.Content] after startup. */
  val templates: StateFlow<AppTemplate>
    get() = templateProvider.value.templates

  /** Store the launch link without starting the app graph before the first draw. */
  internal fun openDeepLink(destination: DeepLink, initial: Boolean) {
    pendingLink = destination
    if (!initial) {
      viewModelScope.launch { deliverPendingLink(app.awaitRootScope()) }
    }
  }

  /** Both paths run on the main thread. Read the latest link only after the scope is ready. */
  private fun deliverPendingLink(scope: Scope) {
    val destination = pendingLink ?: return
    pendingLink = null
    scope.metroDependencyGraph<AppGraph>().deepLinks.open(destination)
  }

  override fun onCleared() {
    if (templateProvider.isInitialized()) {
      templateProvider.value.cancel()
    }
  }
}
