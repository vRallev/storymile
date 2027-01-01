package software.ralf.storymile.overlay

import androidx.compose.runtime.Composable
import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.compose.ComposePresenter

/** Coordinates overlays shared by navigation and playback in the active profile. */
interface OverlayPresenter : ComposePresenter<Unit, OverlayPresenter.Model> {
  /** Supplies the template's foreground content and the actions that can open it. */
  interface Model : BaseModel {
    /** The active overlay, or null when the foreground is clear. */
    val content: BaseModel?

    /** Makes overlay actions available to [children] even when no overlay is visible. */
    @Composable fun <T> withActions(children: @Composable () -> T): T
  }
}
