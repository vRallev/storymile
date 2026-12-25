package software.ralf.storymile.player

import software.ralf.storymile.downloads.DownloadedAudio

/** Keeps a published file's length visible after deletion to model a stale playback handle. */
internal class TestDownloadedFile(private val data: ByteArray) : DownloadedAudio.File {
  override val byteCount: Long = data.size.toLong()
  override val contentType: String = "audio/mpeg"
  var deleted = false

  override suspend fun read(offset: Long, maxBytes: Int): ByteArray? =
    if (deleted) {
      null
    } else {
      data.copyOfRange(
        fromIndex = offset.toInt(),
        toIndex = minOf(byteCount, offset + maxBytes).toInt(),
      )
    }
}
