package software.ralf.storymile.downloads

import software.ralf.storymile.podcast.EpisodeKey

/** Read-only access to completed downloads. Playback does not require permission to download. */
fun interface DownloadedAudio {
  /** Opens the published file for [episode], or returns null to use ordinary playback. */
  suspend fun open(episode: EpisodeKey): File?

  /** Reads one published file by request ID. A replacement download has a different identity. */
  interface File {
    /** Size of the whole file when opened. */
    val byteCount: Long

    /** Audio media type, if known. */
    val contentType: String?

    /**
     * Reads up to [maxBytes] from [offset]. An empty array marks EOF. Returns null if the file was
     * deleted. Storage errors can interrupt a read.
     */
    suspend fun read(offset: Long, maxBytes: Int): ByteArray?
  }
}
