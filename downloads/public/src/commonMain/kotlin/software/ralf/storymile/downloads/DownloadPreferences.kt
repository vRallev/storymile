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
    /** True when the active route uses Wi-Fi or Ethernet. */
    val wifiAvailable: Boolean = false,
  )
}
