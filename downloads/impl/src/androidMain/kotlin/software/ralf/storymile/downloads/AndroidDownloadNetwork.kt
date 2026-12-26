package software.ralf.storymile.downloads

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dev.zacsweers.metro.ContributesBinding
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import software.ralf.storymile.user.UserScope

/** Check the app's default route. A connected Wi-Fi interface may not carry the transfer. */
@ContributesBinding(UserScope::class)
class AndroidDownloadNetwork(application: Application) : DownloadNetwork {
  override val wifi: Flow<Boolean> = callbackFlow {
    val manager = application.getSystemService(ConnectivityManager::class.java)
    if (manager == null) {
      close()
      return@callbackFlow
    }
    val callback =
      object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
          val local =
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
              capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
          trySend(
            local &&
              !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
              capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
          )
        }

        override fun onLost(network: Network) {
          trySend(false)
        }
      }
    manager.registerDefaultNetworkCallback(callback)
    awaitClose { manager.unregisterNetworkCallback(callback) }
  }
}
