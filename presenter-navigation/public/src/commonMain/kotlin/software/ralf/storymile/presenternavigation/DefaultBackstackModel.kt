package software.ralf.storymile.presenternavigation

import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.backstack.nav3.PresenterBackstackModel

/**
 * Default renderer-facing representation of an App Platform presenter backstack.
 *
 * Feature modules can reuse this model when they only need conventional push and pop behavior.
 */
data class DefaultBackstackModel(
  override val backstack: List<BaseModel>,
  override val onBack: () -> Unit,
) : PresenterBackstackModel
