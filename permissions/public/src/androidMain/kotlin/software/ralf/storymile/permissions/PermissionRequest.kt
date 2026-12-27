package software.ralf.storymile.permissions

/** Keeps a pending request active while its owner needs the permission. */
fun interface PermissionRequest {
  /** Withdraw this caller's request. A dialog already shown by Android remains open. */
  fun cancel()
}
