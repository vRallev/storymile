package software.ralf.storymile.database

import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.LocalEpisodeId

/** A download request and its last recorded outcome, including any scheduled retry. */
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
  /** Failure that requires user action. Null while automatic retries are pending. */
  val failure: Failure? = null,
  /** Number of automatic retries scheduled since the last reset. */
  val retryCount: Int = 0,
  /** Earliest permitted attempt in epoch milliseconds, including any server delay. */
  val nextRetryAt: Long? = null,
) {
  /** How the download was requested. */
  enum class Origin {
    /** The user chose to download this episode. */
    MANUAL,

    /** The app selected this episode for automatic download. */
    AUTOMATIC,
  }

  /** Cause of an unfinished transfer. */
  enum class Failure {
    /** Connection failed or the server was temporarily unavailable. */
    NETWORK,

    /** The response could not be used as episode audio. */
    INVALID_RESPONSE,

    /** The device needs more free space. */
    INSUFFICIENT_STORAGE,

    /** An operation on a local file or the database failed. */
    STORAGE,
  }
}
