package software.ralf.storymile

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import software.ralf.app.platform.scope.RootScopeProvider
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.coroutine.addCoroutineScopeScoped
import software.ralf.app.platform.scope.di.metro.addMetroDependencyGraph
import software.ralf.app.platform.scope.register
import software.ralf.storymile.launchanimation.LaunchAnimation
import software.ralf.storymile.theme.LocalDarkThemeOverride
import software.ralf.storymile.theme.StorymileTheme
import software.ralf.storymile.theme.ThemeController
import software.ralf.storymile.theme.ThemeEnvironment
import software.ralf.storymile.util.ReadyRootScopeProvider

/**
 * Owns the application lifecycle and cold-launch reveal. Construction does no graph or storage
 * work. Retain one instance for the application lifetime and call [destroy] when that lifetime
 * ends.
 */
class KmpApplication(
  dispatcher: CoroutineDispatcher = Dispatchers.Default,
  graph: suspend (KmpApplication) -> AppGraph,
) : RootScopeProvider {
  private var rootScopeOrNull: Scope? = null
  private val worker = CoroutineScope(SupervisorJob() + dispatcher)
  private val launchProgress = Animatable(0f)
  private val launchThemeProgress = Animatable(0f)
  private var firstLaunchDarkTheme: Boolean? = null
  private var launchContentComposed = false
  private val launchThemeController = MutableStateFlow<ThemeController?>(null)
  private val initialization =
    worker.async(start = CoroutineStart.LAZY) {
      try {
        val appGraph = graph(this@KmpApplication)
        rootScopeOrNull = Scope.buildRootScope {
          addMetroDependencyGraph(appGraph)
          addCoroutineScopeScoped(appGraph.appScopeCoroutineScopeScoped)
        }
        // Publish before registration because lifecycle callbacks can access the root scope.
        rootScope.register(appGraph.appScopedInstances)
        launchThemeController.value = appGraph.themeController
        coroutineScope { appGraph.launchBlockers.map { async { it.awaitReady() } }.awaitAll() }
        ensureActive()
      } catch (failure: Throwable) {
        destroyScope()
        throw failure
      }
    }

  /**
   * Available to lifecycle callbacks during registration, then to callers after [awaitReady] or
   * inside [Content]'s content.
   */
  override val rootScope: Scope
    get() = checkNotNull(rootScopeOrNull) { "The application scope is not available." }

  /** Starts initialization on the worker and waits without blocking the caller's thread. */
  suspend fun awaitReady() {
    initialization.await()
  }

  /**
   * Shows the boat in the system appearance and animates to the saved choice before revealing
   * [content]. Calls [onAppearanceChanged] with the visible appearance for platform chrome.
   */
  @Composable
  fun Content(
    themeEnvironment: ThemeEnvironment,
    modifier: Modifier = Modifier,
    onAppearanceChanged: (Boolean) -> Unit = {},
    content: @Composable () -> Unit,
  ) {
    var firstFrame by remember(this) { mutableStateOf(false) }
    var ready by
      remember(this) {
        mutableStateOf(initialization.isCompleted && !initialization.isCancelled)
      }
    val controller by launchThemeController.collectAsState()
    val mode = controller?.mode?.collectAsState()?.value
    val currentMode by rememberUpdatedState(mode)
    LaunchedEffect(this, firstFrame) {
      if (firstFrame) {
        awaitReady()
        val modes = checkNotNull(launchThemeController.value).mode
        // Let the composition observe the saved theme before admitting the first screen.
        combine(modes, snapshotFlow { currentMode }) { saved, observed -> saved == observed }
          .first { it }
        ready = true
      }
    }
    val hostDarkTheme = LocalDarkThemeOverride.current ?: isSystemInDarkTheme()
    val initialDarkTheme = firstLaunchDarkTheme ?: hostDarkTheme
    val darkTheme = mode?.isDark(hostDarkTheme) ?: initialDarkTheme
    val useTargetChrome by
      remember(this) {
        derivedStateOf { launchProgress.value >= 1f || launchThemeProgress.value >= 0.5f }
      }
    StorymileTheme(environment = themeEnvironment, darkTheme = darkTheme) {
      SideEffect {
        if (firstLaunchDarkTheme == null) {
          firstLaunchDarkTheme = initialDarkTheme
        }
        onAppearanceChanged(if (useTargetChrome) darkTheme else initialDarkTheme)
      }
      LaunchContent(
        themeEnvironment = themeEnvironment,
        modifier = modifier,
        initialDarkTheme = initialDarkTheme,
        darkTheme = darkTheme,
        ready = ready && mode != null,
        onFirstFrame = { firstFrame = true },
        content = content,
      )
    }
  }

  @Composable
  private fun LaunchContent(
    themeEnvironment: ThemeEnvironment,
    modifier: Modifier,
    initialDarkTheme: Boolean,
    darkTheme: Boolean,
    ready: Boolean,
    onFirstFrame: () -> Unit,
    content: @Composable () -> Unit,
  ) {
    var themeBlendDrawn by remember(this) { mutableStateOf(false) }
    val themeBlendFinished by remember(this) { derivedStateOf { launchThemeProgress.value >= 1f } }
    // First composition can stall the UI thread long enough to skip the color blend.
    val waitForThemeBlend =
      !launchContentComposed && initialDarkTheme != darkTheme && !themeBlendDrawn
    val showContent = ready && !waitForThemeBlend
    if (showContent) {
      SideEffect { launchContentComposed = true }
    }
    LaunchAnimation(
      themeEnvironment = themeEnvironment,
      initialDarkTheme = initialDarkTheme,
      darkTheme = darkTheme,
      themeProgress = launchThemeProgress,
      progress = launchProgress,
      modifier =
        if (waitForThemeBlend && themeBlendFinished) {
          modifier.drawWithContent {
            drawContent()
            if (!size.isEmpty()) {
              themeBlendDrawn = true
            }
          }
        } else {
          modifier
        },
      contentReady = showContent,
      onFirstFrame = onFirstFrame,
    ) {
      if (showContent) {
        content()
      }
    }
  }

  /** Cancels pending startup and releases the scope, including a scope still being created. */
  fun destroy() {
    worker.cancel()
    initialization.invokeOnCompletion { destroyScope() }
  }

  private fun destroyScope() {
    rootScopeOrNull?.destroy()
    rootScopeOrNull = null
  }

  /**
   * Supplies the process-owned application to platform-created hosts, including Android activities.
   */
  interface Provider : ReadyRootScopeProvider {
    /** The same application instance is retained across host recreation. */
    val kmpApplication: KmpApplication

    override val rootScope: Scope
      get() = kmpApplication.rootScope

    override suspend fun awaitRootScope(): Scope {
      kmpApplication.awaitReady()
      return rootScope
    }
  }
}
