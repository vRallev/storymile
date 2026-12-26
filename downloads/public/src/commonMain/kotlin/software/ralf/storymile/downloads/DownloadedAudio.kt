package software.ralf.storymile.downloads

/** Read-only handle to one published file. A replacement download has a different identity. */
interface DownloadedAudio {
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
