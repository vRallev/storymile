package software.ralf.storymile.downloads

import kotlinx.coroutines.flow.StateFlow

/** Download choices and the active connection for this profile. */
interface DownloadPreferences {
  /** Current selection and connection. */
  val state: StateFlow<State>

  /** Apply the choice immediately and save it for future sessions. */
  fun setWifiOnly(enabled: Boolean)

  /** Automatically download queued episodes until disabled. Keep completed files when disabled. */
  fun setAutomaticQueue(enabled: Boolean)

  /** The effective download policy. Wi-Fi only also permits wired networks. */
  data class State(
    /** Require a Wi-Fi or wired connection before starting or continuing a transfer. */
    val wifiOnly: Boolean = true,
    /** True when the profile has opted in to downloading the queue. */
    val automaticQueue: Boolean = false,
    /** True after both saved choices are known. */
    val isLoaded: Boolean = false,
    /** True when the platform can distinguish Wi-Fi and wired connections from cellular. */
    val isSupported: Boolean = true,
    /** True while retrying a failed preference read or write. */
    val hasError: Boolean = false,
    /** Current default route, observed again each time the profile starts. */
    val network: Network = Network.UNKNOWN,
  ) {
    /** Whether new and ongoing transfers can use the current route. */
    val canTransfer: Boolean
      get() =
        when (network) {
          Network.UNKNOWN,
          Network.OFFLINE -> false
          Network.WIFI,
          Network.ETHERNET,
          Network.UNSUPPORTED -> true
          Network.CELLULAR,
          Network.OTHER -> !wifiOnly
        }
  }

  /** The app's default connection, independent of the user's Wi-Fi preference. */
  enum class Network {
    /** Waiting for the initial network callback. */
    UNKNOWN,
    /** No usable internet connection. */
    OFFLINE,
    /** A wireless LAN with internet access. */
    WIFI,
    /** A wired connection with internet access. */
    ETHERNET,
    /** A route that can use mobile data. */
    CELLULAR,
    /** An online route whose transport is unknown. */
    OTHER,
    /** Route detection is unavailable. Allow best-effort transfers. */
    UNSUPPORTED,
  }
}
