package software.ralf.storymile.workers

/** Platform integration. Operations for the same [WorkId] are serialized by the scheduler. */
interface WorkBackend {
  /** Submit or update the job. Completion means that the platform accepted it. */
  suspend fun schedule(id: WorkId, request: WorkRequest)

  /** Stop work belonging to this owner and key. */
  suspend fun cancel(id: WorkId)
}
