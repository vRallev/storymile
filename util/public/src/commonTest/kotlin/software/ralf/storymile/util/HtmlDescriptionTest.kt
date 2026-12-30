package software.ralf.storymile.util

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import kotlin.test.Test

class HtmlDescriptionTest {
  @Test
  fun `feed markup becomes readable text with line breaks and decoded entities`() {
    assertThat(
        HtmlDescription.plainText(
          "<p>Science &amp; stories&nbsp;&#8212; &#x1F30D;</p><div>With <b>guests</b>.<br>Every week.</div>",
        ),
      )
      .isEqualTo("Science & stories — 🌍\n\nWith guests.\nEvery week.")
  }

  @Test
  fun `hidden markup is omitted and encoded tags remain literal text`() {
    assertThat(
        HtmlDescription.plainText(
          "<style>\np { color: red; }\n</style><!-- hidden --><script>ignore()</script>About &lt;science&gt; &unknown; &#99999999;",
        ),
      )
      .isEqualTo("About <science> &unknown; �")
  }

  @Test
  fun `quoted delimiters malformed markup and HTML entities retain readable content`() {
    assertThat(
        HtmlDescription.plainText(
          "<p title=\"1 > 0\">Caf&eacute; &NotEqualTilde; &#X1F30D;<p>Second <b>paragraph",
        ),
      )
      .isEqualTo("Café ≂̸ 🌍\n\nSecond paragraph")
  }

  @Test
  fun `entities decode once including unicode while unknown names remain text`() {
    assertThat(
        HtmlDescription.plainText(
          "&ldquo;Hello&nbsp;&#233;&#x1F30D;&rdquo; &amp;lt; &unknown;",
        ),
      )
      .isEqualTo("“Hello é🌍” &lt; &unknown;")
  }

  @Test
  fun `a URL query mixed with encoded markup remains literal`() {
    assertThat(HtmlDescription.plainText("Science & news &")).isEqualTo("Science & news &")
    assertThat(HtmlDescription.plainText("Story & notes &amp; music"))
      .isEqualTo("Story & notes & music")
    assertThat(HtmlDescription.plainText("https://example.org/?a=1&b=2 &lt;br&gt; &amp;lt;"))
      .isEqualTo("https://example.org/?a=1&b=2 <br> &lt;")
  }

  @Test
  fun `nested blocks separate paragraphs and keep inline text together`() {
    assertThat(
        HtmlDescription.plainText("<div>First <b>line</b><br>More<p>Next</p></div><p>Last</p>"),
      )
      .isEqualTo("First line\nMore\nNext\n\nLast")
  }

  @Test
  fun `plain text paragraphs and angle comparisons are preserved`() {
    assertThat(HtmlDescription.plainText("  First\t line\u00a0here.\r\n \r\n\r\n Second.  "))
      .isEqualTo("First line here.\n\nSecond.")
    assertThat(HtmlDescription.plainText("One < two & three\n\nAnother paragraph."))
      .isEqualTo("One < two & three\n\nAnother paragraph.")
    assertThat(HtmlDescription.plainText("2 < 3 and 5 > 4")).isEqualTo("2 < 3 and 5 > 4")
  }

  @Test
  fun `chapter lines keep paragraph breaks and intentional Unicode spacing`() {
    val notes =
      " \t00:00 Intro\t \u00a0show\r01:00\tPart\u2003one\r\n \n \t\n 02:00\u00a0\u00a0End\u2002"
    assertThat(HtmlDescription.plainText(notes))
      .isEqualTo("00:00 Intro show\n01:00 Part\u2003one\n\n02:00 End")
  }

  @Test
  fun `mixed line endings preserve adjacent lines and collapse blank paragraphs`() {
    val text = "\r\n\u2003First\r\nSecond\rThird\n \t\u00a0\r\n\rFourth\u2002 \n\n"
    assertThat(HtmlDescription.plainText(text)).isEqualTo("First\nSecond\nThird\n\nFourth")
  }

  @Test
  fun `single line summaries trim the edges and preserve intentional spacing`() {
    assertThat(HtmlDescription.plainText("\u2002Story\u2003time 🌍\u2002"))
      .isEqualTo("Story\u2003time 🌍")
    assertThat(HtmlDescription.plainText("Story   time")).isEqualTo("Story time")
    assertThat(HtmlDescription.plainText("Story\t\u00a0time")).isEqualTo("Story time")
  }

  @Test
  fun `absent or empty descriptions return null`() {
    listOf(null, "", "  ", "<p> &nbsp; </p>\n").forEach {
      assertThat(HtmlDescription.plainText(it)).isNull()
    }
  }
}
