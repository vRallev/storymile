package software.ralf.storymile.downloads

import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.datetime.format.DateTimeComponents

/** A Retry-After header can specify either a delay in seconds or an absolute HTTP date. */
internal fun retryAfter(header: String?, now: Instant): Instant? {
  val value = header?.trim()?.takeIf { it.isNotEmpty() } ?: return null
  if (value.all { it in '0'..'9' }) {
    // Ignore unrepresentable delays instead of letting a malformed header block future retries.
    val seconds = value.toIntOrNull()?.takeIf { it > 0 } ?: return null
    return now + seconds.seconds
  }

  // The general RFC 1123 format also accepts dates without seconds or an explicit GMT zone.
  if (value.length != 29 || !value.endsWith(" GMT")) {
    return null
  }
  return try {
    DateTimeComponents.Formats.RFC_1123.parseOrNull(value)?.toInstantUsingOffset()?.takeIf {
      it > now
    }
  } catch (_: IllegalArgumentException) {
    // A syntactically valid header can still name an impossible calendar date.
    null
  }
}
