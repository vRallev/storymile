package software.ralf.storymile.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.StateFlow
import software.ralf.app.platform.presenter.backstack.nav3.LocalBackstackScope
import software.ralf.app.platform.presenter.backstack.nav3.requireNotNull
import software.ralf.storymile.login.SignOutPresenter
import software.ralf.storymile.theme.ThemeController
import software.ralf.storymile.user.User
import software.ralf.storymile.user.UserManager
import software.ralf.storymile.user.UserScope

@Inject
@ContributesBinding(UserScope::class)
class SettingsPresenterImpl(
  private val themeController: ThemeController,
  private val user: StateFlow<User>,
  private val userManager: UserManager,
  private val signOutPresenter: SignOutPresenter,
) : SettingsPresenter {
  @Composable
  override fun present(input: Unit): SettingsPresenter.Model {
    val backstack = LocalBackstackScope.requireNotNull()
    var selectedSection by remember { mutableStateOf(SettingsPresenter.Section.PLAYBACK) }
    val themeMode by themeController.mode.collectAsState()
    val currentUser by user.collectAsState()
    val isGuest = currentUser.isGuest
    val signOut = if (isGuest) null else signOutPresenter.present(currentUser.storageId)
    return SettingsPresenter.Model(
      account =
        if (isGuest) SettingsPresenter.Account.Guest else SettingsPresenter.Account.SignedIn,
      onAccountAction = signOut?.onRequest ?: { userManager.setSignedIn(signedIn = true) },
      signOutDialog = signOut?.dialog,
      selectedSection = selectedSection,
      themeMode = themeMode,
      onSelectSection = { selectedSection = it },
      onSelectThemeMode = { themeController.setMode(it) },
      onBack = { backstack.pop() },
    )
  }
}
