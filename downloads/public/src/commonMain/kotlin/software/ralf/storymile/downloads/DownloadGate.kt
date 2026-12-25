package software.ralf.storymile.downloads

import kotlinx.coroutines.flow.StateFlow

/**
 * Controls advance downloads. Existing downloads remain playable and deletable at any access level.
 */
interface DownloadGate {
  /** Current access for this profile. Observe changes before starting or resuming transfers. */
  val access: StateFlow<Access>

  /** Determines which download controls the app can offer. */
  enum class Access {
    /** This platform does not support advance downloads. */
    UNAVAILABLE,

    /** The profile cannot start new downloads. */
    LOCKED,

    /** Manual and automatic downloads are allowed. */
    ENABLED,
  }
}
