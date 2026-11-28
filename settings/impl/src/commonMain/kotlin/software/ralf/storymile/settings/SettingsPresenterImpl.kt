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
import software.ralf.storymile.settings.SettingsPresenter.Account
import software.ralf.storymile.theme.ThemeController
import software.ralf.storymile.user.UserManager
import software.ralf.storymile.user.UserScope
import software.ralf.storymile.user.UserSessionState
import software.ralf.storymile.user.UserSessionState.Operation

@Inject
@ContributesBinding(UserScope::class)
class SettingsPresenterImpl(
  private val themeController: ThemeController,
  private val userManager: UserManager,
) : SettingsPresenter {
  @Composable
  override fun present(input: Unit): SettingsPresenter.Model {
    val backstack = LocalBackstackScope.requireNotNull()
    val themeMode by themeController.mode.collectAsState()
    val session by userManager.state.collectAsState()
    val active = session as? UserSessionState.Active
    val account = if (active?.user?.isGuest == false) Account.Fake else Account.Guest
    val operation = active?.operation
    val canChangeAccount = operation == Operation.IDLE || operation == Operation.FAILED
    var selectedSection by remember { mutableStateOf(SettingsPresenter.Section.PLAYBACK) }
    var confirmSignOut by remember(account, canChangeAccount) { mutableStateOf(false) }

    return SettingsPresenter.Model(
      account = account,
      selectedSection = selectedSection,
      themeMode = themeMode,
      onSelectSection = { selectedSection = it },
      onSelectThemeMode = { themeController.setMode(it) },
      onBack = { backstack.pop() },
      onAccountLongPress =
        if (!canChangeAccount) {
          null
        } else if (account == Account.Guest) {
          { userManager.signIn() }
        } else {
          { confirmSignOut = true }
        },
      signOutConfirmation =
        if (confirmSignOut) {
          SettingsPresenter.SignOutConfirmation(
            onConfirm = { keepFiles ->
              if (confirmSignOut) {
                confirmSignOut = false
                userManager.signOut(keepData = keepFiles)
              }
            },
            onDismiss = { confirmSignOut = false },
          )
        } else {
          null
        },
      accountChangeFailed = operation == Operation.FAILED,
    )
  }
}
