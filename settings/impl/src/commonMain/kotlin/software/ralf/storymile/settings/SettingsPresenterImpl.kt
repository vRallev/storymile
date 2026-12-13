package software.ralf.storymile.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import software.ralf.app.platform.presenter.backstack.nav3.LocalBackstackScope
import software.ralf.app.platform.presenter.backstack.nav3.requireNotNull
import software.ralf.storymile.player.PlaybackPreferences
import software.ralf.storymile.theme.ThemeController
import software.ralf.storymile.user.UserScope
import software.ralf.storymile.user.UserSession

@Inject
@ContributesBinding(UserScope::class)
class SettingsPresenterImpl(
  private val playbackPreferences: PlaybackPreferences,
  private val themeController: ThemeController,
  private val userSession: UserSession,
) : SettingsPresenter {
  @Composable
  override fun present(input: Unit): SettingsPresenter.Model {
    val backstack = LocalBackstackScope.requireNotNull()
    var selectedSection by remember { mutableStateOf(SettingsPresenter.Section.PLAYBACK) }
    val playback by playbackPreferences.state.collectAsState()
    val themeMode by themeController.mode.collectAsState()
    val currentUser by userSession.user.collectAsState()
    val isGuest = currentUser.isGuest
    return SettingsPresenter.Model(
      account =
        if (isGuest) SettingsPresenter.Account.Guest else SettingsPresenter.Account.SignedIn,
      onAccountLongPress = { userSession.setSignedIn(signedIn = isGuest) },
      selectedSection = selectedSection,
      defaultSpeed = playback.defaultSpeed,
      skipIntervalSeconds = playback.skipIntervalSeconds,
      themeMode = themeMode,
      onSelectSection = { selectedSection = it },
      onSelectDefaultSpeed = { playbackPreferences.setDefaultSpeed(it) },
      onSelectSkipInterval = { playbackPreferences.setSkipIntervalSeconds(it) },
      onSelectThemeMode = { themeController.setMode(it) },
      onBack = { backstack.pop() },
    )
  }
}
