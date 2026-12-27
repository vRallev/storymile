package software.ralf.storymile.workers

import androidx.work.ExistingWorkPolicy
import androidx.work.WorkInfo
import software.ralf.storymile.workers.WorkRequest.Network

/** Persist the requested policy in tags so it survives a process restart. */
internal class AndroidWorkPolicy(network: Network, val expedited: Boolean) {
  val networkTag = "network:${network.name}"

  /** Keep the job that started this process unless its network requirement has changed. */
  fun forExistingWork(existing: WorkInfo?): ExistingWorkPolicy {
    if (existing == null) {
      return ExistingWorkPolicy.KEEP
    }
    val promote =
      expedited && existing.state == WorkInfo.State.ENQUEUED && EXPEDITED !in existing.tags
    return if (networkTag !in existing.tags || promote) {
      ExistingWorkPolicy.REPLACE
    } else {
      ExistingWorkPolicy.KEEP
    }
  }

  companion object {
    const val EXPEDITED = "expedited"
  }
}
