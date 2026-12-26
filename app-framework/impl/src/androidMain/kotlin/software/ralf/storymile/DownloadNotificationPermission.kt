package software.ralf.storymile

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.datastore.core.IOException
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.first
import software.ralf.app.platform.scope.di.metro.metroDependencyGraph
import software.ralf.storymile.downloads.AndroidDownloadJobs

/** Ask once, with a download in progress and a visible activity. Denial never blocks transfers. */
@RequiresApi(33)
@Composable
internal fun DownloadNotificationPermission(app: KmpApplication) {
  val graph = app.rootScope.metroDependencyGraph<AppGraph>()
  val session by graph.userManager.userSession.collectAsState()
  val context = LocalContext.current
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  val permission = Manifest.permission.POST_NOTIFICATIONS
  val launcher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      if (granted) {
        AndroidDownloadJobs.forSession(session).onNotificationPermissionGranted()
      }
    }
  LaunchedEffect(session, lifecycle) {
    if (context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
      return@LaunchedEffect
    }
    val preferences = graph.storage.preferences("download_notifications")
    val asked = booleanPreferencesKey("asked")
    try {
      lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
        if (preferences.data.first()[asked] == true) {
          return@repeatOnLifecycle
        }
        AndroidDownloadJobs.forSession(session).awaitTransfer()
        preferences.edit { it[asked] = true }
        launcher.launch(permission)
      }
    } catch (_: IOException) {
      // Storage can be full. Skip the prompt instead of interrupting download recovery.
    }
  }
}
