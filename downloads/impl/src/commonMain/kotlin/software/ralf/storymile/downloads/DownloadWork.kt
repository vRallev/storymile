package software.ralf.storymile.downloads

import software.ralf.storymile.downloads.DownloadRepository.Status

/**
 * Scheduling depends on the outstanding requests. Notification updates must not restart the job.
 */
internal data class DownloadWork(
  val request: Request? = null,
  val progress: DownloadProgress? = null,
  private val locked: Boolean = false,
) {
  /**
   * Only a new manual request may expedite background work. Restored requests are ordinary work.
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
            (it.status is Status.Waiting || it.status is Status.Downloading)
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
        progress =
          if (!preferences.canTransfer) {
            null
          } else {
            // Keep delayed requests in the same job, but omit them from the notification.
            DownloadProgress.from(
              outstanding.filter { it.status is Status.Downloading || it.status == Status.Pending },
            )
          },
      )
    }
  }

  /** Remember manual requests separately so only user actions can expedite a job. */
  data class Request(val wifiOnly: Boolean, val manualIds: Set<Long>)
}
