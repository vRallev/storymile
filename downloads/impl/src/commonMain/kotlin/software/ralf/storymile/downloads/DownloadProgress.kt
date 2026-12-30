package software.ralf.storymile.downloads

import software.ralf.storymile.downloads.DownloadRepository.Download
import software.ralf.storymile.downloads.DownloadRepository.Status
import software.ralf.storymile.podcast.EpisodeSnapshot

/** Visible progress changes independently of the requests that keep the worker running. */
internal sealed interface DownloadProgress {
  /** All eligible episodes left to download, including those waiting for a transfer slot. */
  val count: Int
  val artworkUrl: String?

  companion object {
    private val sizes = DownloadSizeFormatter()

    /** Pending requests alone must not keep a worker active or trigger a permission prompt. */
    fun from(outstanding: List<Download>): DownloadProgress? {
      if (outstanding.size == 1) {
        val download = outstanding.single()
        val transfer = download.status as? Status.Downloading ?: return null
        return Single(
          episode = download.episode,
          percent = transfer.percent,
          downloaded = sizes.format(transfer.bytes),
          total = transfer.total?.takeIf { it > 0 }?.let { sizes.format(it) },
        )
      }

      // Only the active transfers need a stable cover and a progress label.
      val active = outstanding.filter { it.status is Status.Downloading }.sortedBy { it.id }
      if (active.isEmpty()) {
        return null
      }

      // InboxStyle has six lines. Reserve the last for the overflow count when needed.
      val lines = if (outstanding.size > 6) 5 else 6
      val limit = (lines - active.size).coerceAtLeast(0)
      val queued = ArrayList<Download>(limit)
      for (row in outstanding) {
        if (row.status != Status.Pending || limit == 0) {
          continue
        }
        // Keep only the next few requests, manual first and oldest first in each group.
        var index = queued.size
        while (index > 0 && row.precedes(queued[index - 1])) {
          index--
        }
        if (index < limit) {
          if (queued.size == limit) {
            queued.removeAt(queued.lastIndex)
          }
          queued.add(index, row)
        }
      }
      return Batch(
        count = outstanding.size,
        active =
          active.map {
            Transfer(episode = it.episode, percent = (it.status as Status.Downloading).percent)
          },
        queuedTitles = queued.map { it.episode.episode.title },
      )
    }

    private fun Download.precedes(other: Download): Boolean =
      if (automatic == other.automatic) id < other.id else !automatic

    /** A missing content length affects only this episode. */
    private val Status.Downloading.percent: Int?
      get() {
        val length = total?.takeIf { it > 0 } ?: return null
        return (100.0 * bytes / length).toInt().coerceIn(minimumValue = 0, maximumValue = 100)
      }
  }

  /** Round byte sizes before comparing updates so sub-display changes do not rebuild the card. */
  data class Single(
    val episode: EpisodeSnapshot,
    val percent: Int?,
    val downloaded: String,
    val total: String?,
  ) : DownloadProgress {
    override val count = 1
    override val artworkUrl = episode.artworkUrl
  }

  /** Only the first queued titles fit in the expanded list. Count the entire queue. */
  data class Batch(
    override val count: Int,
    val active: List<Transfer>,
    val queuedTitles: List<String>,
  ) : DownloadProgress {
    override val artworkUrl = active.firstNotNullOfOrNull { it.episode.artworkUrl }

    val queuedCount: Int
      get() = count - active.size
  }

  data class Transfer(val episode: EpisodeSnapshot, val percent: Int?) {
    val title = episode.episode.title
  }
}
