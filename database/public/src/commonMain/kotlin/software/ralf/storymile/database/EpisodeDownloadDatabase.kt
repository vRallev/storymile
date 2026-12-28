package software.ralf.storymile.database

import kotlinx.coroutines.flow.Flow
import software.ralf.storymile.podcast.EpisodeSnapshot

/** Stores download metadata independently of the episode queue and saved library. */
interface EpisodeDownloadDatabase {
  /** Newest requests first, with each automatic batch in its original queue order. */
  val downloads: Flow<List<EpisodeDownload>>

  /** Whether any queue entries still need an automatic request. */
  val queueNeedsDownloads: Flow<Boolean>

  /** Make all queued episodes eligible for automatic downloads again. */
  suspend fun clearQueueDownloadExclusions()

  /** Request missing downloads in queue order. Recheck exclusions and membership at write time. */
  suspend fun requestQueueDownloads()

  /** Drop unfinished automatic requests when the user disables queue downloads. */
  suspend fun cancelPendingQueueDownloads()

  /**
   * Returns a new download ID or the existing ID for [episode]. A manual request promotes an
   * automatic download without replacing the file or resetting its completion state.
   */
  suspend fun requestDownload(episode: EpisodeSnapshot, origin: EpisodeDownload.Origin): Long

  /**
   * After publishing the file, record its positive [byteCount] and optional [contentType]. Ignores
   * requests that have already completed or been removed.
   */
  suspend fun completeDownload(downloadId: Long, byteCount: Long, contentType: String?)

  /** Mark an unfinished request as failed until the user retries or removes it. */
  suspend fun failDownload(downloadId: Long, failure: EpisodeDownload.Failure)

  /** Clear completion and failure information before starting a fresh request. */
  suspend fun resetDownload(downloadId: Long)

  /**
   * Removes the request and excludes its current queue entry from automation. Releases metadata
   * held only by this download. The caller owns the file.
   */
  suspend fun removeDownload(downloadId: Long)
}
