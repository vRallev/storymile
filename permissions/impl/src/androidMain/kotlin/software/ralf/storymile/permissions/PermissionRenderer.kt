package software.ralf.storymile.permissions

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import software.ralf.app.platform.inject.ContributesRenderer
import software.ralf.app.platform.renderer.ComposeRenderer

/** Keeps one Activity Result launcher registered even while no permission is pending. */
@ContributesRenderer
class PermissionRenderer : ComposeRenderer<PermissionPresenter.Model>() {
  @Composable
  override fun Compose(model: PermissionPresenter.Model, modifier: Modifier) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Android can return a result to a recreated activity. The repository owns the actual grant.
    var launchedId by rememberSaveable { mutableStateOf<String?>(null) }
    val launcher =
      rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        val id = launchedId
        launchedId = null
        if (id != null) {
          model.onResult(id)
        }
      }

    val request = model.request
    LaunchedEffect(lifecycle, request?.id) {
      lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
        model.onResume()
        val name = request?.permission?.manifestName ?: return@repeatOnLifecycle
        if (!request.claim()) {
          return@repeatOnLifecycle
        }
        launchedId = request.id
        if (launcher.tryLaunch(name)) {
          request.onLaunched()
        } else {
          // Android could not display a dialog. Release this attempt without recording it.
          launchedId = null
          model.onResult(request.id)
        }
      }
    }
  }

  private fun ActivityResultLauncher<String>.tryLaunch(permission: String): Boolean {
    return try {
      launch(permission)
      true
    } catch (_: ActivityNotFoundException) {
      false
    } catch (_: SecurityException) {
      false
    } catch (_: IllegalStateException) {
      // The activity may have unregistered during recreation.
      false
    }
  }
}
