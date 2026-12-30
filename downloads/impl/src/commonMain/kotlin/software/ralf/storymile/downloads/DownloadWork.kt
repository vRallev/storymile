package software.ralf.storymile.downloads

import software.ralf.storymile.downloads.DownloadRepository.Download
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

      val manualIds = mutableSetOf<Long>()
      val visible = mutableListOf<Download>()
      var requested = false
      val canTransfer = preferences.canTransfer
      for (download in downloads.downloads) {
        if (!download.isOutstanding(preferences)) {
          continue
        }
        requested = true
        if (!download.automatic) {
          manualIds.add(download.id)
        }
        // Delayed requests keep the job scheduled without appearing in the notification.
        if (
          canTransfer &&
            (download.status is Status.Downloading || download.status == Status.Pending)
        ) {
          visible.add(download)
        }
      }
      if (!requested) {
        return DownloadWork()
      }

      return DownloadWork(
        request = Request(wifiOnly = preferences.wifiOnly, manualIds = manualIds),
        progress = if (visible.isEmpty()) null else DownloadProgress.from(visible),
      )
    }

    private fun Download.isOutstanding(preferences: DownloadPreferences.State): Boolean =
      (!automatic || preferences.automaticQueue) &&
        (status is Status.Waiting || status is Status.Downloading)
  }

  /** Remember manual requests separately so only user actions can expedite a job. */
  data class Request(val wifiOnly: Boolean, val manualIds: Set<Long>)
}
