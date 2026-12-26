package software.ralf.storymile.downloads

/** Formats episode sizes and storage totals in decimal units. */
class DownloadSizeFormatter {
  private val units = listOf("KB", "MB", "GB", "TB")

  /** Round to at most one decimal place, including when rounding changes the unit. */
  fun format(bytes: Long): String {
    if (bytes < 1_000) {
      return "$bytes B"
    }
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
}
