package software.ralf.storymile.downloads

/** A platform transfer that can keep running while the app is suspended. */
fun interface BackgroundEpisodeTransfer {
  /**
   * Writes and validates one attempt in the request's partial file. The caller owns publication,
   * cancellation and retries. Return null to stream with the configured audio source instead.
   */
  suspend fun download(
    downloadId: Long,
    url: String,
    onProgress: (Long, Long?) -> Unit,
  ): EpisodeTransfer.Result?
}
