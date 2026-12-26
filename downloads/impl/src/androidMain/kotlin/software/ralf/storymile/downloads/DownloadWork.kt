package software.ralf.storymile.downloads

import software.ralf.storymile.downloads.DownloadRepository.Status

/**
 * Scheduling depends on the outstanding requests. Notification updates must not restart the job.
 */
internal data class DownloadWork(
  val request: Request? = null,
  val progress: Progress? = null,
  private val locked: Boolean = false,
) {
  /**
   * Only a new manual request may start a user-initiated job. Restored requests are ordinary work.
   */
  fun isNewManualRequest(previous: DownloadWork?): Boolean {
    if (previous == null || previous.locked || request == null) {
      return false
    }
    return request.manualIds.any { it !in previous.request?.manualIds.orEmpty() }
  }

  companion object {
    /** Do not cancel a persisted job while the profile is still recovering from process death. */
    fun from(
      downloads: DownloadRepository.State,
      access: DownloadGate.Access,
      preferences: DownloadPreferences.State,
    ): DownloadWork? {
      if (access != DownloadGate.Access.ENABLED) {
        return DownloadWork(locked = true)
      }
      if (downloads.isLoading || !preferences.isLoaded) {
        return null
      }

      val outstanding =
        downloads.downloads.filter {
          (!it.automatic || preferences.automaticQueue) &&
            (it.status == Status.Pending || it.status is Status.Downloading)
        }
      if (outstanding.isEmpty()) {
        return DownloadWork()
      }

      return DownloadWork(
        request =
          Request(
            wifiOnly = preferences.wifiOnly,
            manualIds = outstanding.filterNot { it.automatic }.mapTo(mutableSetOf()) { it.id },
          ),
        progress = progress(outstanding, preferences),
      )
    }

    private fun progress(
      outstanding: List<DownloadRepository.Download>,
      preferences: DownloadPreferences.State,
    ): Progress? {
      val active = outstanding.mapNotNull { it.status as? Status.Downloading }
      if (active.isEmpty() || (preferences.wifiOnly && !preferences.wifiAvailable)) {
        return null
      }
      if (active.any { (it.total ?: 0) <= 0 }) {
        return Progress(count = active.size, percent = null)
      }
      val total = active.sumOf { checkNotNull(it.total).toDouble() }
      val percent = (100 * active.sumOf { it.bytes.toDouble() } / total).toInt()
      return Progress(
        count = active.size,
        percent = percent.coerceIn(minimumValue = 0, maximumValue = 100),
      )
    }
  }

  /** Persist the route constraint. Track manual requests separately from queue automation. */
  data class Request(val wifiOnly: Boolean, val manualIds: Set<Long>)

  /** Combine bytes across the running transfers. Pending episodes do not have a known size yet. */
  data class Progress(val count: Int, val percent: Int?)
}
