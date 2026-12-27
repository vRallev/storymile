package software.ralf.storymile

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import software.ralf.app.platform.inject.ContributesRenderer
import software.ralf.app.platform.renderer.ComposeRenderer
import software.ralf.app.platform.renderer.Render

/** Register the permission launcher at the same position on every activity creation. */
@ContributesRenderer
class AndroidRootRenderer : ComposeRenderer<AndroidRootPresenter.Model>() {
  @Composable
  override fun Compose(model: AndroidRootPresenter.Model, modifier: Modifier) {
    Render(model.template, modifier)
    Render(model.permissions)
  }
}
