package software.ralf.storymile.episodedetails

import kotlinx.datetime.LocalDate
import kotlinx.datetime.format.DateTimeComponents
import kotlinx.datetime.format.MonthNames
import kotlinx.datetime.format.Padding
import kotlinx.datetime.format.char

// Keep the formatter's padding and sign rules for years outside the ordinary four-digit range.
private fun dateFormat(months: MonthNames) = LocalDate.Format {
  monthName(months)
  char(' ')
  day(Padding.NONE)
  chars(", ")
  year()
}

private val fullFormat by lazy { dateFormat(MonthNames.ENGLISH_FULL) }
private val shortFormat by lazy { dateFormat(MonthNames.ENGLISH_ABBREVIATED) }

/** Shows the publisher's calendar date. Omit the label if the feed has no usable date. */
fun publicationDateText(publishedAt: String?, abbreviated: Boolean = false): String? {
  val value = publishedAt?.trim()?.takeIf { it.isNotEmpty() } ?: return null
  val date =
    try {
      // Choose one parser from the separators. Validate the full timestamp without shifting zones.
      when {
        ' ' in value -> DateTimeComponents.Formats.RFC_1123.parseOrNull(value)?.toLocalDate()
        'T' in value || 't' in value ->
          DateTimeComponents.Formats.ISO_DATE_TIME_OFFSET.parseOrNull(value)?.toLocalDate()
        else -> LocalDate.Formats.ISO.parseOrNull(value)
      }
    } catch (_: IllegalArgumentException) {
      // The fields can parse successfully but describe an impossible date such as February 31.
      null
    }
  date ?: return null
  if (date.year !in 1000..9999) {
    return (if (abbreviated) shortFormat else fullFormat).format(date)
  }
  val months = if (abbreviated) MonthNames.ENGLISH_ABBREVIATED else MonthNames.ENGLISH_FULL
  return "${months.names[date.month.ordinal]} ${date.day}, ${date.year}"
}
