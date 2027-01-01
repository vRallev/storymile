package software.ralf.storymile.downloads

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import software.ralf.app.platform.inject.ContributesRenderer
import software.ralf.app.platform.renderer.ComposeRenderer
import software.ralf.app.platform.renderer.Render
import software.ralf.storymile.design.supportsListDetailPanes
import software.ralf.storymile.downloads.impl.generated.resources.Res
import software.ralf.storymile.downloads.impl.generated.resources.download_removed
import software.ralf.storymile.downloads.impl.generated.resources.download_undo
import software.ralf.storymile.presenternavigation.DefaultBackstackModel
import software.ralf.storymile.presenternavigation.LocalRetainRoot
import software.ralf.storymile.theme.AppTheme

/** Keep the list and its Undo offer alive across window size changes. */
@ContributesRenderer
class DownloadsRenderer : ComposeRenderer<DownloadsPresenterImpl.Model>() {
  @Composable
  override fun Compose(model: DownloadsPresenterImpl.Model, modifier: Modifier) {
    BoxWithConstraints(modifier.fillMaxSize().background(AppTheme.colorScheme.background)) {
      val wide = maxWidth.supportsListDetailPanes(LocalDensity.current.fontScale)
      val details = model.openedEpisode.takeUnless { wide }
      // Only keep completed downloads behind an episode opened in this pane. Transfers, Undo
      // and other destinations keep the default lifetime.
      val retain =
        details != null && model.removal == null && model.page.count == model.page.downloads.size
      CompositionLocalProvider(LocalRetainRoot provides retain) {
        Render(
          model =
            DefaultBackstackModel(
              backstack = listOfNotNull(model.page, details) + model.discovery,
              onBack = model.onBack,
            ),
          modifier = Modifier.fillMaxSize(),
        )
      }
      val host = remember { SnackbarHostState() }
      val message = stringResource(Res.string.download_removed)
      val undo = stringResource(Res.string.download_undo)
      LaunchedEffect(model.removal) {
        val removal = model.removal ?: return@LaunchedEffect
        try {
          val result =
            host.showSnackbar(
              message = message,
              actionLabel = undo,
              duration = SnackbarDuration.Long,
            )
          if (result == SnackbarResult.ActionPerformed) {
            removal.undo()
          }
        } finally {
          removal.dismiss()
        }
      }
      SnackbarHost(
        hostState = host,
        modifier = Modifier.align(Alignment.BottomCenter).widthIn(max = 560.dp),
      )
    }
  }
}
