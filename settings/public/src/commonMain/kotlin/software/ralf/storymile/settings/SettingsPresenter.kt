package software.ralf.storymile.settings

import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.compose.ComposePresenter
import software.ralf.storymile.theme.ThemeMode

/** Presents the account and preferences for the active session. */
interface SettingsPresenter : ComposePresenter<Unit, SettingsPresenter.Model> {
  /** Account state shown on the Settings screen. */
  sealed interface Account {
    /** Session without a signed-in account. */
    data object Guest : Account

    /** Session with a signed-in account. */
    data object SignedIn : Account
  }

  /** Preference sections available in the detail pane. */
  enum class Section {
    /** Playback speed, skip interval, and resume behavior. */
    PLAYBACK,
    /** Offline listening and storage. */
    DOWNLOADS,
    /** Display preferences. */
    APPEARANCE,
    /** Notification preferences. */
    NOTIFICATIONS,
    /** Privacy preferences. */
    PRIVACY,
  }

  /** A playback interval with one slider tick per option. */
  data class Interval(
    /** Current selection in [optionsInSeconds]. */
    val seconds: Int,
    /** Supported durations in display order. */
    val optionsInSeconds: List<Int>,
    /** Saves the selected duration in seconds for the current profile. */
    val onSelect: (Int) -> Unit,
  )

  /** State and actions for the Settings overview. */
  data class Model(
    /** Account state for the active session. */
    val account: Account,
    /** Signs in with the simulated account or opens sign-out confirmation. */
    val onAccountAction: () -> Unit,
    /** The sign-out confirmation, if open. */
    val signOutDialog: BaseModel?,
    /** Section displayed in the detail pane. Starts at [Section.PLAYBACK]. */
    val selectedSection: Section,
    /** Playback rate for shows without a custom speed, as a multiple of normal speed. */
    val defaultSpeed: Float,
    /** Interval for both skip buttons. */
    val skipInterval: Interval,
    /** How far to rewind after a long pause or app restart. Zero disables rewind. */
    val rewindOnResume: Interval,
    /** The current app appearance preference. */
    val themeMode: ThemeMode,
    /** Selects a section in the detail pane. */
    val onSelectSection: (Section) -> Unit,
    /** Saves the default playback rate for the current profile. */
    val onSelectDefaultSpeed: (Float) -> Unit,
    /** Applies an appearance preference to the app. */
    val onSelectThemeMode: (ThemeMode) -> Unit,
    /** Returns to the screen that opened Settings. */
    val onBack: () -> Unit,
  ) : BaseModel
}
