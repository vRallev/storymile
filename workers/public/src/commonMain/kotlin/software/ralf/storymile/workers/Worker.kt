package software.ralf.storymile.workers

/**
 * One attempt at a background operation. Read current state on each attempt. The platform may
 * interrupt a run and start a new one in another process.
 *
 * Contribute the implementation into the owner's Metro map with a stable `@StringKey` and a
 * `@ForScope` binding for either the app or the active user.
 */
fun interface Worker {
  /** Run until the work finishes or the caller or owner cancels the coroutine. */
  suspend fun run(): Result

  /** The platform uses this outcome to decide whether to reschedule the work. */
  enum class Result {
    /** No more work is pending. */
    SUCCESS,
    /** A temporary problem prevented completion. Try again after a delay. */
    RETRY,
    /** This request cannot succeed. Wait for a new request. */
    FAILURE,
  }
}
