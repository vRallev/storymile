package software.ralf.storymile.downloads

import dev.zacsweers.metro.ContributesBinding
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import platform.Network.nw_interface_type_cellular
import platform.Network.nw_interface_type_wifi
import platform.Network.nw_interface_type_wired
import platform.Network.nw_path_get_status
import platform.Network.nw_path_monitor_cancel
import platform.Network.nw_path_monitor_create
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.Network.nw_path_status_satisfied
import platform.Network.nw_path_uses_interface_type
import platform.darwin.dispatch_get_main_queue
import software.ralf.storymile.user.UserScope

/** Reject a mixed path when iOS can still route the transfer over cellular. */
@OptIn(ExperimentalForeignApi::class)
@ContributesBinding(UserScope::class)
class IosDownloadNetwork : DownloadNetwork {
  override val route: Flow<DownloadPreferences.Network> = callbackFlow {
    val monitor = nw_path_monitor_create()
    if (monitor == null) {
      trySend(DownloadPreferences.Network.OFFLINE)
      close()
      return@callbackFlow
    }
    nw_path_monitor_set_queue(monitor, dispatch_get_main_queue())
    nw_path_monitor_set_update_handler(monitor) { path ->
      trySend(
        when {
          nw_path_get_status(path) != nw_path_status_satisfied ->
            DownloadPreferences.Network.OFFLINE
          nw_path_uses_interface_type(path, nw_interface_type_cellular) ->
            DownloadPreferences.Network.CELLULAR
          nw_path_uses_interface_type(path, nw_interface_type_wifi) ->
            DownloadPreferences.Network.WIFI
          nw_path_uses_interface_type(path, nw_interface_type_wired) ->
            DownloadPreferences.Network.ETHERNET
          else -> DownloadPreferences.Network.OTHER
        },
      )
    }
    nw_path_monitor_start(monitor)
    awaitClose { nw_path_monitor_cancel(monitor) }
  }
}
