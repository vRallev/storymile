package software.ralf.storymile.downloads

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dev.zacsweers.metro.ContributesBinding
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import software.ralf.storymile.downloads.DownloadPreferences.Network as Route
import software.ralf.storymile.user.UserScope

/** Check the app's default route. A connected Wi-Fi interface may not carry the transfer. */
@ContributesBinding(UserScope::class)
class AndroidDownloadNetwork(application: Application) : DownloadNetwork {
  override val route: Flow<Route> = callbackFlow {
    val manager = application.getSystemService(ConnectivityManager::class.java)
    if (manager == null) {
      close()
      return@callbackFlow
    }
    val callback =
      object : ConnectivityManager.NetworkCallback() {
        private var current: Network? = null

        override fun onAvailable(network: Network) {
          current = network
        }

        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
          if (current == network) {
            trySend(capabilities.route())
          }
        }

        override fun onLost(network: Network) {
          // A handoff may already have selected another default network.
          if (current == network) {
            current = null
            trySend(Route.OFFLINE)
          }
        }
      }
    manager.registerDefaultNetworkCallback(callback)
    awaitClose { manager.unregisterNetworkCallback(callback) }
  }

  private fun NetworkCapabilities.route(): Route =
    when {
      !hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
        !hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) -> Route.OFFLINE
      hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> Route.OTHER
      hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
        hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Route.WIFI
      else -> Route.OTHER
    }
}
