package software.ralf.storymile.approot

import androidx.compose.runtime.Composable
import androidx.compose.runtime.withCompositionLocal
import dev.zacsweers.metro.Inject
import software.ralf.app.platform.presenter.compose.ComposePresenter
import software.ralf.app.platform.presenter.compose.backgesture.BackGestureDispatcherPresenter
import software.ralf.app.platform.presenter.compose.backgesture.LocalBackGestureDispatcherPresenter
import software.ralf.storymile.templates.AppTemplate
import software.ralf.storymile.user.UserPresenter

/** Shares the host's back dispatcher with every destination in the active user's template. */
@Inject
class AppRootPresenter(
  private val userPresenter: UserPresenter<AppTemplate>,
  private val backGestureDispatcherPresenter: BackGestureDispatcherPresenter,
) : ComposePresenter<Unit, AppTemplate> {
  @Composable
  override fun present(input: Unit): AppTemplate =
    withCompositionLocal(
      LocalBackGestureDispatcherPresenter provides backGestureDispatcherPresenter,
    ) {
      userPresenter.present(Unit)
    }
}
