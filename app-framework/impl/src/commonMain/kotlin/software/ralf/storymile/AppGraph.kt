package software.ralf.storymile

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Multibinds
import software.ralf.app.platform.scope.Scoped
import software.ralf.app.platform.scope.coroutine.CoroutineScopeScoped
import software.ralf.storymile.deeplinks.DeepLinkHandler
import software.ralf.storymile.launchanimation.LaunchBlocker
import software.ralf.storymile.storage.Storage
import software.ralf.storymile.theme.ThemeController
import software.ralf.storymile.user.UserManager
import software.ralf.storymile.util.Platform

/**
 * Shared interface for the application graph. Final graphs live in platform source sets so they can
 * provide platform-specific dependencies.
 */
@ContributesTo(AppScope::class)
interface AppGraph {
  /** Platform used by the running application. */
  val platform: Platform

  /** Preferences, files, and caches owned by the app scope. */
  @ForScope(AppScope::class) val storage: Storage

  /** Appearance preference shared by the app's hosts. */
  val themeController: ThemeController

  /** Platform entry points deliver destinations here before or after the first template. */
  val deepLinks: DeepLinkHandler

  /** The active local profile and its user scope. */
  val userManager: UserManager

  /** Startup work that must finish before the launch animation reveals the app. */
  @Multibinds(allowEmpty = true) val launchBlockers: Set<LaunchBlocker>

  /** All [Scoped] instances that share the application lifecycle. */
  @ForScope(AppScope::class) @Multibinds(allowEmpty = true) val appScopedInstances: Set<Scoped>

  /** Coroutine scope that lives as long as the application scope. */
  @ForScope(AppScope::class) val appScopeCoroutineScopeScoped: CoroutineScopeScoped
}
