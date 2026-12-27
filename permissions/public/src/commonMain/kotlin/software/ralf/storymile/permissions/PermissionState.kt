package software.ralf.storymile.permissions

/** Current system grant, independent of the app's prompt history. */
enum class PermissionState {
  /** The system granted this permission. */
  GRANTED,

  /** The permission is required and the app does not have it. */
  NOT_GRANTED,

  /** The platform does not require the permission. */
  NOT_REQUIRED;

  /** Whether this permission allows the feature to proceed. */
  val isGranted: Boolean
    get() = this != NOT_GRANTED
}
