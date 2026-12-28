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

      // Keep the oldest active cover stable as new requests arrive. The repository starts
      // pending manual requests before automatic ones, oldest first in each group.
      val oldestFirst = outstanding.sortedBy { it.id }
      val active = oldestFirst.mapNotNull { download ->
        val transfer = download.status as? Status.Downloading ?: return@mapNotNull null
        Transfer(episode = download.episode, percent = transfer.percent)
      }
      if (active.isEmpty()) {
        return null
      }

      // InboxStyle has six lines. Reserve the last for the overflow count when needed.
      val lines = if (outstanding.size > 6) 5 else 6
      val waiting = oldestFirst.asSequence().filter { it.status == Status.Pending }
      val ordered = waiting.filterNot { it.automatic } + waiting.filter { it.automatic }
      return Batch(
        count = outstanding.size,
        active = active,
        queuedTitles =
          ordered
            .take((lines - active.size).coerceAtLeast(0))
            .map { it.episode.episode.title }
            .toList(),
      )
    }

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
