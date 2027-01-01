package software.ralf.storymile.overlay

import androidx.compose.runtime.Composable
import androidx.compose.runtime.withCompositionLocal
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import software.ralf.app.platform.presenter.BaseModel
import software.ralf.storymile.downloads.DownloadUpsellPresenter
import software.ralf.storymile.downloads.LocalOpenDownloadUpsell
import software.ralf.storymile.user.UserScope

/** Shares one offer across all download controls, including those above the tab backstack. */
@Inject
@ContributesBinding(UserScope::class)
class OverlayPresenterImpl(private val downloadUpsellPresenter: DownloadUpsellPresenter) :
  OverlayPresenter {
  @Composable
  override fun present(input: Unit): Model = Model(downloadUpsellPresenter.present(Unit))

  /** Keep feature-specific actions and overlay selection out of the profile presenter. */
  data class Model(private val upsell: DownloadUpsellPresenter.Model) : OverlayPresenter.Model {
    override val content: BaseModel?
      get() = upsell.overlay

    @Composable
    override fun <T> withActions(children: @Composable () -> T): T =
      withCompositionLocal(LocalOpenDownloadUpsell provides upsell.onRequest) { children() }
  }
}
