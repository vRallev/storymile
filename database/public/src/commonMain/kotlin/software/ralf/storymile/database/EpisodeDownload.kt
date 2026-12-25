package software.ralf.storymile.database

import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.LocalEpisodeId

/** A pending or completed audio download in one profile. */
data class EpisodeDownload(
  /** File identity for this request. Downloading again after removal gets a new ID. */
  val downloadId: Long,
  /** Stable episode identity shared with the queue, history and playback progress. */
  val episodeId: LocalEpisodeId,
  /** Latest stored episode and show details, including any feed corrections. */
  val snapshot: EpisodeSnapshot,
  /** Media URL at request time. A feed refresh can change the URL in [snapshot]. */
  val sourceUrl: String,
  /** Whether the user requested this download directly. */
  val origin: Origin,
  /** Actual file size in bytes, or null until the transfer completes. */
  val byteCount: Long?,
  /** Media type of the completed file, if known. */
  val contentType: String?,
) {
  /** How the download was requested. */
  enum class Origin {
    /** The user chose to download this episode. */
    MANUAL,

    /** The app selected this episode for automatic download. */
    AUTOMATIC,
  }
}
