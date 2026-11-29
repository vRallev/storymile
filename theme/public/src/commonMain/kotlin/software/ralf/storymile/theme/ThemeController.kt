package software.ralf.storymile.theme

import kotlinx.coroutines.flow.StateFlow

/** Shares the appearance preference across the app's UI hosts. */
interface ThemeController {
  /** The selected appearance. Follows the system until the saved preference loads. */
  val mode: StateFlow<ThemeMode>

  /** Applies [mode] to the app and saves it for future launches. */
  fun setMode(mode: ThemeMode)

  /** Selects the opposite appearance, using [systemDarkTheme] when following the system. */
  fun toggle(systemDarkTheme: Boolean)
}
