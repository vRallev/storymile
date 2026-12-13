package software.ralf.storymile.settings

import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.compose.ComposePresenter

/** Presents account and playback preferences on the active user's backstack. */
interface SettingsPresenter<ModelT : BaseModel> : ComposePresenter<Unit, ModelT>
