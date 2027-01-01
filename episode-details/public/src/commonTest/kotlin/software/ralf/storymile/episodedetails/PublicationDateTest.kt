package software.ralf.storymile.episodedetails

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import kotlin.test.Test

class PublicationDateTest {
  @Test
  fun `short list dates keep the year and the publisher's day`() {
    assertThat(publicationDateText(publishedAt = "2027-01-01T00:30:00+09:00", abbreviated = true))
      .isEqualTo("Jan 1, 2027")
  }

  @Test
  fun `RSS timestamps show the publication date without the time or offset`() {
    assertThat(publicationDateText("Tue, 29 Dec 2026 10:45:00 +0000"))
      .isEqualTo("December 29, 2026")
    assertThat(publicationDateText("Tue, 01 Sep 2026 12:00:00 GMT")).isEqualTo("September 1, 2026")
  }

  @Test
  fun `RSS and ISO dates keep the publisher's day across midnight`() {
    assertThat(publicationDateText("31 Dec 2026 23:30:00 -0800")).isEqualTo("December 31, 2026")
    assertThat(publicationDateText("2027-01-01T00:30:00+09:00")).isEqualTo("January 1, 2027")
    assertThat(publicationDateText("2027-01-01")).isEqualTo("January 1, 2027")
    assertThat(publicationDateText(" 2024-02-29t23:59:59Z ")).isEqualTo("February 29, 2024")
  }

  @Test
  fun `ISO dates retain year padding and signs`() {
    assertThat(publicationDateText("0099-04-02")).isEqualTo("April 2, 0099")
    assertThat(publicationDateText("-0001-04-02")).isEqualTo("April 2, -0001")
    assertThat(publicationDateText("+10000-04-02")).isEqualTo("April 2, +10000")
  }

  @Test
  fun `missing or invalid dates have no publication label`() {
    for (value in listOf(null, " ", "unknown", "31 Feb 2026 12:00:00 GMT", "2027-01-01Tbad")) {
      assertThat(publicationDateText(value)).isNull()
    }
  }
}
