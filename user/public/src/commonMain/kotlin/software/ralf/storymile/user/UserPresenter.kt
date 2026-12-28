package software.ralf.storymile.user

import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.compose.ComposePresenter
import software.ralf.storymile.deeplinks.DeepLink

/**
 * Presents the active user's navigation and playback, resetting child state when the user changes.
 */
interface UserPresenter<ModelT : BaseModel> : ComposePresenter<UserPresenter.Input, ModelT> {
  /** Navigation for the active profile. */
  data class Input(
    /** A pending destination. Clearing it leaves the current screen in place. */
    val deepLink: DeepLink? = null,
  )
}
