package software.ralf.storymile

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import software.ralf.app.platform.renderer.ComposeAndroidRendererFactory
import software.ralf.app.platform.renderer.renderCompose
import software.ralf.app.platform.scope.di.metro.metroDependencyGraph
import software.ralf.storymile.deeplinks.DeepLinkActions
import software.ralf.storymile.theme.AndroidThemeEnvironment

/** Android entry point that renders the shared template stream. */
class MainActivity : ComponentActivity() {
  private val app: KmpApplication.Provider
    get() = application as KmpApplication.Provider

  private val templates = lazy {
    // Content has awaited startup. Open the latest link before creating TemplateProvider.
    intent.deepLink()?.let { app.rootScope.metroDependencyGraph<AppGraph>().deepLinks.open(it) }
    val viewModel by viewModels<MainActivityViewModel>()
    viewModel.templates
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    if (savedInstanceState != null) {
      // Android can restore the original launch intent. Keep only an undelivered action.
      val action = savedInstanceState.getString(STARTUP_ACTION)
      if (action != null || intent.deepLink() != null) {
        setIntent(Intent(intent).setAction(action))
      }
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      // The shared boat reveal owns the launch transition.
      splashScreen.setOnExitAnimationListener { it.remove() }
    }
    enableEdgeToEdge()
    val insetsController = WindowCompat.getInsetsController(window, window.decorView)

    setContent {
      // The Android interop renderer does not forward the root modifier.
      Box(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }) {
        app.kmpApplication.Content(
          themeEnvironment = remember { AndroidThemeEnvironment() },
          onAppearanceChanged = { darkTheme ->
            insetsController.isAppearanceLightStatusBars = !darkTheme
          },
        ) {
          val rendererFactory = remember {
            ComposeAndroidRendererFactory.createForComposeUi(rootScopeProvider = app)
          }
          val template by templates.value.collectAsState()
          rendererFactory.renderCompose(template)
        }
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    val destination = intent.deepLink() ?: return
    setIntent(intent)
    // Before the first template, each tap replaces the previous launch destination.
    if (templates.isInitialized()) {
      lifecycleScope.launch {
        app.awaitRootScope().metroDependencyGraph<AppGraph>().deepLinks.open(destination)
      }
    }
  }

  override fun onSaveInstanceState(outState: Bundle) {
    super.onSaveInstanceState(outState)
    if (!templates.isInitialized() && intent.deepLink() != null) {
      outState.putString(STARTUP_ACTION, intent.action)
    }
  }

  private fun Intent.deepLink() = DeepLinkActions.decode(action, flags)

  private companion object {
    const val STARTUP_ACTION = "startupAction"
  }
}
