package software.ralf.storymile.episodedetails

import kotlinx.datetime.LocalDate
import kotlinx.datetime.format.DateTimeComponents
import kotlinx.datetime.format.MonthNames
import kotlinx.datetime.format.Padding
import kotlinx.datetime.format.char

private val publicationDateFormat = LocalDate.Format {
  monthName(MonthNames.ENGLISH_FULL)
  char(' ')
  day(Padding.NONE)
  chars(", ")
  year()
}

/** Shows the publisher's calendar date. Omit the label if the feed has no usable date. */
internal fun publicationDateText(publishedAt: String?): String? {
  val value = publishedAt?.trim()?.takeIf { it.isNotEmpty() } ?: return null
  val date =
    try {
      // Read the date directly so a time zone conversion cannot move it to another day.
      DateTimeComponents.Formats.RFC_1123.parseOrNull(value)?.toLocalDate()
        ?: DateTimeComponents.Formats.ISO_DATE_TIME_OFFSET.parseOrNull(value)?.toLocalDate()
        ?: LocalDate.Formats.ISO.parseOrNull(value)
    } catch (_: IllegalArgumentException) {
      // The fields can parse successfully but describe an impossible date such as February 31.
      null
    }
  return date?.let { publicationDateFormat.format(it) }
}
