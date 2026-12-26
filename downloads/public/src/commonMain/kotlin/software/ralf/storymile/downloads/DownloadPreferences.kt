package software.ralf.storymile.downloads

import kotlinx.coroutines.flow.StateFlow

/** Network restrictions for new and active downloads in this profile. */
interface DownloadPreferences {
  /** Current selection and connection. */
  val state: StateFlow<State>

  /** Apply the choice immediately and save it for future sessions. */
  fun setWifiOnly(enabled: Boolean)

  /** The effective download policy. Wi-Fi only also permits wired networks. */
  data class State(
    /** Require a Wi-Fi or wired connection before starting or continuing a transfer. */
    val wifiOnly: Boolean = true,
    /** True after reading the saved choice or receiving a new selection. */
    val isLoaded: Boolean = false,
    /** True when the platform can distinguish Wi-Fi and wired connections from cellular. */
    val isSupported: Boolean = true,
    /** True while retrying a failed preference read or write. */
    val hasError: Boolean = false,
    /** True when the active route uses Wi-Fi or Ethernet. */
    val wifiAvailable: Boolean = false,
  )
}
