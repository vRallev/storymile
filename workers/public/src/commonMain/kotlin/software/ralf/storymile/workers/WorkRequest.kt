package software.ralf.storymile.workers

/** Scheduling hints for one worker. Always verify actual eligibility when the worker runs. */
data class WorkRequest(
  /** Worker to run in the scheduler's scope. */
  val key: WorkKey,
  /** Required network where supported by the platform. */
  val network: Network = Network.NONE,
  /** Request prompt execution for an explicit user action, subject to platform limits. */
  val expedited: Boolean = false,
) {
  /** Network required to start work. */
  enum class Network {
    /** Work can run offline. */
    NONE,
    /** Any connected network. */
    CONNECTED,
    /** Wi-Fi or a wired connection. */
    WIFI,
  }
}
