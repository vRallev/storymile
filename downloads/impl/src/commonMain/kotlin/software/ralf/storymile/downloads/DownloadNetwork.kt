package software.ralf.storymile.downloads

import kotlinx.coroutines.flow.Flow

/** Observes the active route. Platforms without reliable route information return null. */
interface DownloadNetwork {
  /** True for Wi-Fi or Ethernet routes that do not use cellular data. */
  val wifi: Flow<Boolean>?
}
