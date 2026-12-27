package software.ralf.storymile.workers

/**
 * Schedules background work for the injected app or user scope. The platform selects when to run
 * the worker. Execution can be limited to the lifetime of the current process.
 */
interface WorkScheduler {
  /** Keep one job per key and owner. Update the constraints if they change. */
  fun schedule(request: WorkRequest)

  /** Stop pending and running work for this [key] in the same scope. */
  fun cancel(key: WorkKey)
}
