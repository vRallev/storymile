package software.ralf.storymile.downloads

import kotlinx.coroutines.flow.Flow

/** Observes the active route. Platforms without reliable route information return null. */
interface DownloadNetwork {
  /** Reports connectivity even when downloads are allowed over cellular. */
  val route: Flow<DownloadPreferences.Network>?
}
