package software.ralf.storymile.downloads

import kotlin.time.Instant
import kotlinx.coroutines.flow.StateFlow
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.podcast.EpisodeSnapshot

/** Manages advance downloads for one profile, independently of the current playback cache. */
interface DownloadRepository {
  /** Requests and transfer progress in display order. */
  val state: StateFlow<State>

  /**
   * Waits for startup recovery and opens the completed file for [episode] at any access level.
   * Returns null if the file is unavailable or its size does not match the recorded size.
   */
  suspend fun openAudio(episode: EpisodeKey): DownloadedAudio?

  /** Request a manual copy or promote an automatic download while access is enabled. */
  fun download(episode: EpisodeSnapshot)

  /** Include previously deleted episodes when the user enables automatic queue downloads. */
  fun clearQueueDownloadExclusions()

  /** Retry a failed request or bring a scheduled attempt forward. Respect server delays. */
  fun retry(downloadId: Long)

  /** Removes an unfinished request and its partial file. Preserves completed downloads. */
  fun cancel(downloadId: Long)

  /**
   * Cancels and removes the given requests before scheduling more transfers. Requests added after
   * the selection are unaffected. If a deletion fails, the remaining deletions still run.
   */
  fun delete(downloadIds: Collection<Long>)

  /** The profile's download list and any failure outside an individual transfer. */
  data class State(
    /** Newest requests first, with each automatic batch in its original queue order. */
    val downloads: List<Download> = emptyList(),
    /** True until the stored requests and files have been reconciled. */
    val isLoading: Boolean = true,
    /** Storage error while loading or updating the list. */
    val failure: DownloadFailure? = null,
  )

  /** A single request, including the latest episode details. */
  data class Download(
    /** Identifies this request until it is removed. */
    val id: Long,
    /** Current metadata for the requested episode. */
    val episode: EpisodeSnapshot,
    /** True if no manual request has claimed this download. */
    val automatic: Boolean,
    /** Current progress or outcome. */
    val status: Status,
  )

  /** Progress of a request. Only [Complete] files are playable. */
  sealed interface Status {
    /** A request that the user can cancel before it starts transferring. */
    sealed interface Waiting : Status

    /** No usable default connection. */
    data object WaitingForNetwork : Waiting

    /** Online but restricted to Wi-Fi or Ethernet. */
    data object WaitingForWifi : Waiting

    /** Automatically resumes when the device has enough space. */
    data object WaitingForStorage : Waiting

    /** Waiting for a transfer slot or download access. */
    data object Pending : Waiting

    /** A temporary failure released the transfer slot until the next attempt. */
    data class Retrying(
      /** Earliest automatic retry time, subject to connection and access. */
      val at: Instant,
      /** True when the app chose the delay and the user can skip it. */
      val canRetryNow: Boolean = true,
    ) : Waiting

    /** The current attempt is writing a partial file. */
    data class Downloading(
      /** Bytes stored so far in this attempt. */
      val bytes: Long,
      /** Expected file size, or null for an unknown length. */
      val total: Long?,
    ) : Status

    /** The whole file is available for offline playback. */
    data class Complete(
      /** Actual size of the published file. */
      val byteCount: Long,
      /** Media type from the server, when known. */
      val contentType: String? = null,
    ) : Status

    /** This attempt stopped. Call [retry] after resolving the problem. */
    data class Failed(
      /** The reason the download stopped. */
      val reason: DownloadFailure,
    ) : Status
  }
}

/** Removes one request and its files at any access level. */
fun DownloadRepository.delete(downloadId: Long) {
  delete(listOf(downloadId))
}
