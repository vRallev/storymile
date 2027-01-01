package software.ralf.storymile.downloads

import androidx.compose.runtime.compositionLocalOf
import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.compose.ComposePresenter

/** Offers Plus above the player or episode details without leaving the current screen. */
interface DownloadUpsellPresenter : ComposePresenter<Unit, DownloadUpsellPresenter.Model> {
  /** The profile shares one offer across all manual download controls. */
  interface Model : BaseModel {
    /** Opens the offer if the profile still needs Plus. */
    val onRequest: () -> Unit

    /** The offer to render above the app, or null when closed. */
    val overlay: BaseModel?
  }
}

/** Opens the profile's offer. A null action leaves locked download controls disabled. */
val LocalOpenDownloadUpsell = compositionLocalOf<(() -> Unit)?> { null }
