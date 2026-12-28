package software.ralf.storymile.downloads

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import kotlin.test.Test
import kotlin.time.Instant

class RetryAfterTest {
  private val now = Instant.parse("2026-12-28T00:00:00Z")

  @Test
  fun `a retry delay and an HTTP date give the same absolute deadline`() {
    val expected = Instant.parse("2026-12-28T00:02:00Z")
    assertThat(retryAfter(" 120 ", now)).isEqualTo(expected)
    assertThat(retryAfter("Mon, 28 Dec 2026 00:02:00 GMT", now)).isEqualTo(expected)
  }

  @Test
  fun `invalid or expired limits do not interfere with backoff`() {
    for (header in
      listOf(
        null,
        "",
        "0",
        "-1",
        "+1",
        "1.5",
        "9999999999999999999999999",
        "Mon, 28 Dec 2026 00:00:00 GMT",
        "Sun, 27 Dec 2026 00:00:00 GMT",
        "Mon, 31 Feb 2027 00:02:00 GMT",
        "Mon, 28 Dec 2026 00:02:00 PST",
      )) {
      assertThat(retryAfter(header, now)).isNull()
    }
  }
}
