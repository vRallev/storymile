package software.ralf.storymile.downloads

/** Audio bytes held by completed files and the active partial files in this profile. */
val DownloadRepository.State.storageBytes: Long
  get() = downloads.sumOf { download ->
    when (val status = download.status) {
      is DownloadRepository.Status.Complete -> status.byteCount
      is DownloadRepository.Status.Downloading -> status.bytes
      is DownloadRepository.Status.Pending,
      is DownloadRepository.Status.Failed -> 0L
    }
  }

/** Formats storage usage in decimal units with at most one fractional digit. */
fun formatDownloadSize(bytes: Long): String {
  if (bytes < 1_000) {
    return "$bytes B"
  }
  val units = listOf("KB", "MB", "GB", "TB")
  var index = 0
  var divisor = 1_000L
  while (index < units.lastIndex && bytes >= divisor * 1_000 - divisor / 20) {
    index++
    divisor *= 1_000
  }
  val tenths = (bytes / divisor) * 10 + (bytes % divisor + divisor / 20) / (divisor / 10)
  val value = if (tenths % 10 == 0L) "${tenths / 10}" else "${tenths / 10}.${tenths % 10}"
  return "$value ${units[index]}"
}
