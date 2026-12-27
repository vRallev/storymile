package software.ralf.storymile.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.backstack.nav3.LocalBackstackScope
import software.ralf.app.platform.presenter.backstack.nav3.requireNotNull
import software.ralf.storymile.downloads.DownloadGate
import software.ralf.storymile.downloads.DownloadPreferences
import software.ralf.storymile.downloads.DownloadRepository
import software.ralf.storymile.downloads.storageBytes
import software.ralf.storymile.login.SignOutPresenter
import software.ralf.storymile.player.PlaybackPreferences
import software.ralf.storymile.theme.ThemeController
import software.ralf.storymile.theme.ThemeMode
import software.ralf.storymile.user.SubscriptionTier
import software.ralf.storymile.user.UserScope
import software.ralf.storymile.user.UserSession

@Inject
@ContributesBinding(UserScope::class, binding = binding<SettingsPresenter<*>>())
class SettingsPresenterImpl(
  private val playbackPreferences: PlaybackPreferences,
  private val downloads: DownloadRepository,
  private val downloadGate: DownloadGate,
  private val downloadPreferences: DownloadPreferences,
  private val themeController: ThemeController,
  private val userSession: UserSession,
  private val signOutPresenter: Lazy<SignOutPresenter>,
) : SettingsPresenter<SettingsPresenterImpl.Model> {
  @Composable
  override fun present(input: Unit): Model {
    val backstack = LocalBackstackScope.requireNotNull()
    var selectedSection by remember { mutableStateOf(Section.PLAYBACK) }
    val playback by playbackPreferences.state.collectAsState()
    val themeMode by themeController.mode.collectAsState()
    val currentUser by userSession.user.collectAsState()
    val signedInTier = if (currentUser.isGuest) null else currentUser.subscriptionTier
    val signOut = if (signedInTier == null) null else signOutPresenter.value.present(Unit)
    return Model(
      signedInTier = signedInTier,
      onAccountClick = signOut?.onRequest ?: {},
      // Temporary account shortcut. Keep the same local profile throughout the cycle.
      onAccountLongClick = {
        when (signedInTier) {
          null -> userSession.setSignedIn(signedIn = true)
          SubscriptionTier.BASIC -> userSession.setSubscriptionTier(SubscriptionTier.PLUS)
          SubscriptionTier.PLUS -> userSession.setSignedIn(signedIn = false)
        }
      },
      signOutDialog = signOut?.dialog,
      selectedSection = selectedSection,
      downloads = downloadSettings(),
      defaultSpeed = playback.defaultSpeed,
      adjustTimesForSpeed = playback.adjustTimesForSpeed,
      skipInterval =
        Interval(
          seconds = playback.skipIntervalSeconds,
          optionsInSeconds = PlaybackPreferences.skipIntervalsInSeconds,
          onSelect = { playbackPreferences.setSkipIntervalSeconds(it) },
        ),
      rewindOnResume =
        Interval(
          seconds = playback.rewindOnResumeSeconds,
          optionsInSeconds = PlaybackPreferences.rewindOnResumeOptionsInSeconds,
          onSelect = { playbackPreferences.setRewindOnResumeSeconds(it) },
        ),
      themeMode = themeMode,
      onSelectSection = { selectedSection = it },
      onSelectDefaultSpeed = { playbackPreferences.setDefaultSpeed(it) },
      onAdjustTimesForSpeed = { playbackPreferences.setAdjustTimesForSpeed(it) },
      onSelectThemeMode = { themeController.setMode(it) },
      onBack = { backstack.pop() },
    )
  }

  @Composable
  private fun downloadSettings(): Downloads? {
    val access by downloadGate.access.collectAsState()
    if (access == DownloadGate.Access.UNAVAILABLE) {
      return null
    }
    val preference by downloadPreferences.state.collectAsState()
    val state by downloads.state.collectAsState()
    // Confirm a snapshot of the IDs. New requests must survive an open dialog.
    var deleting by remember { mutableStateOf<List<Long>?>(null) }
    val ids = deleting
    return Downloads(
      locked = access == DownloadGate.Access.LOCKED,
      wifiOnly = if (preference.isSupported) preference.wifiOnly else null,
      automaticQueue = preference.automaticQueue,
      preferenceReady = preference.isLoaded,
      preferenceError = preference.hasError,
      storageBytes = if (state.isLoading) null else state.storageBytes,
      storageError = state.failure != null,
      onWifiOnly = { downloadPreferences.setWifiOnly(it) },
      onAutomaticQueue = { enabled ->
        // Access can change before the last rendered switch receives a tap.
        if (downloadGate.access.value == DownloadGate.Access.ENABLED) {
          downloadPreferences.setAutomaticQueue(enabled)
        }
      },
      onRequestDelete =
        if (state.downloads.isEmpty()) null
        else {
          { deleting = downloads.state.value.downloads.map { it.id } }
        },
      onConfirm =
        ids?.let { requests ->
          {
            deleting = null
            downloads.delete(requests)
          }
        },
      onDismiss = { deleting = null },
    )
  }

  /** Download controls for this profile. Existing files remain manageable at any tier. */
  data class Downloads(
    val locked: Boolean,
    val wifiOnly: Boolean?,
    val automaticQueue: Boolean,
    val preferenceReady: Boolean,
    val preferenceError: Boolean,
    val storageBytes: Long?,
    val storageError: Boolean,
    val onWifiOnly: (Boolean) -> Unit,
    val onAutomaticQueue: (Boolean) -> Unit,
    val onRequestDelete: (() -> Unit)?,
    val onConfirm: (() -> Unit)?,
    val onDismiss: () -> Unit,
  )

  /** The selected detail pane in the wide layout. */
  enum class Section {
    PLAYBACK,
    DOWNLOADS,
    APPEARANCE,
    NOTIFICATIONS,
    PRIVACY,
  }

  /** Each slider tick selects one of [optionsInSeconds]. */
  data class Interval(
    val seconds: Int,
    val optionsInSeconds: List<Int>,
    val onSelect: (Int) -> Unit,
  )

  /** State and actions for the Settings renderer. */
  data class Model(
    /** Guests have no signed-in tier, even though they have Basic access. */
    val signedInTier: SubscriptionTier?,
    val onAccountClick: () -> Unit,
    val onAccountLongClick: () -> Unit,
    val signOutDialog: BaseModel?,
    val selectedSection: Section,
    val downloads: Downloads?,
    val defaultSpeed: Float,
    val adjustTimesForSpeed: Boolean,
    val skipInterval: Interval,
    val rewindOnResume: Interval,
    val themeMode: ThemeMode,
    val onSelectSection: (Section) -> Unit,
    val onSelectDefaultSpeed: (Float) -> Unit,
    val onAdjustTimesForSpeed: (Boolean) -> Unit,
    val onSelectThemeMode: (ThemeMode) -> Unit,
    val onBack: () -> Unit,
  ) : BaseModel
}
