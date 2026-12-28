package software.ralf.storymile

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import software.ralf.app.platform.scope.Scoped
import software.ralf.app.platform.scope.coroutine.CoroutineScopeScoped
import software.ralf.storymile.deeplinks.DeepLinkHandler
import software.ralf.storymile.deeplinks.DefaultDeepLinkHandler
import software.ralf.storymile.launchanimation.LaunchBlocker
import software.ralf.storymile.storage.Storage
import software.ralf.storymile.theme.ThemeController
import software.ralf.storymile.theme.ThemeMode
import software.ralf.storymile.user.UserManager
import software.ralf.storymile.user.UserSession
import software.ralf.storymile.util.Platform

internal class StartupTestGraph(
  dispatcher: CoroutineDispatcher,
  override val appScopedInstances: Set<Scoped> = emptySet(),
  launchBlockers: Set<LaunchBlocker> = emptySet(),
  loadTheme: suspend () -> ThemeMode = { ThemeMode.SYSTEM },
) : AppGraph {
  override val platform: Platform = Platform.Desktop.Linux
  override val deepLinks: DeepLinkHandler = DefaultDeepLinkHandler()
  override val storage: Storage
    get() = error("Startup lifecycle tests do not use storage.")

  override val appScopeCoroutineScopeScoped =
    CoroutineScopeScoped(dispatcher + SupervisorJob() + CoroutineName("StartupTest"))

  private val startupTheme by lazy {
    object : ThemeController, LaunchBlocker {
      private val currentMode = MutableStateFlow(ThemeMode.SYSTEM)
      override val mode: StateFlow<ThemeMode> = currentMode
      private val loading =
        appScopeCoroutineScopeScoped.createChild().async {
          currentMode.value = loadTheme()
        }

      override suspend fun awaitReady() {
        loading.await()
      }

      override fun setMode(mode: ThemeMode) = Unit

      override fun toggle(systemDarkTheme: Boolean) = Unit
    }
  }

  override val themeController: ThemeController
    get() = startupTheme

  override val launchBlockers by lazy { launchBlockers + startupTheme }

  override val userManager: UserManager =
    object : UserManager {
      override val userSession: StateFlow<UserSession>
        get() = error("Startup lifecycle tests do not use a user session.")

      override val profileWipeState: StateFlow<UserManager.ProfileWipeState> =
        MutableStateFlow(UserManager.ProfileWipeState.IDLE)

      override fun signOutAndWipeStorage(storageId: String) {
        error("Startup lifecycle tests do not wipe profiles.")
      }
    }
}
