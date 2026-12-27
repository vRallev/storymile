package software.ralf.storymile.permissions

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import software.ralf.app.platform.inject.ContributesRenderer
import software.ralf.app.platform.renderer.ComposeRenderer

/** These platforms grant permissions without a system dialog. */
@ContributesRenderer
class PermissionRenderer : ComposeRenderer<PermissionPresenter.Model>() {
  @Composable override fun Compose(model: PermissionPresenter.Model, modifier: Modifier) = Unit
}
