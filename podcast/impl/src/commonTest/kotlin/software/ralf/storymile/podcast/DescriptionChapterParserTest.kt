package software.ralf.storymile.podcast

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds

class DescriptionChapterParserTest {
  @Test
  fun `plain text supports brackets blank lines and times longer than an hour`() {
    val description =
      "Topics\n0:00 Intro\n\n[12:00] Middle\n65:30 - Final topic\nLinks\n90:00 Other show"
    assertThat(DescriptionChapterParser.decode(description))
      .containsExactly(
        EpisodeChapter(title = "Intro", start = 0.seconds),
        EpisodeChapter(title = "Middle", start = 720.seconds),
        EpisodeChapter(title = "Final topic", start = 3930.seconds),
      )
  }

  @Test
  fun `missing line breaks before parenthesized markers do not include the preamble or credits`() {
    val description =
      "<p>Today's guests.(00:00) Intro(03:00) First topic(1:02:30)&nbsp;Final topic</p><p>Host: Sam</p>"
    assertThat(DescriptionChapterParser.decode(description))
      .containsExactly(
        EpisodeChapter(title = "Intro", start = 0.seconds),
        EpisodeChapter(title = "First topic", start = 180.seconds),
        EpisodeChapter(title = "Final topic", start = 3750.seconds),
      )
  }

  @Test
  fun `numbered topics can start late and end with a bonus segment`() {
    val description =
      """
      Today's stories
      1. First topic (Source) (25:54)

      2. Second topic (32:36)
      3. Third topic (41:12)

      - Listener questions (1:06:02)
      Follow us
      """
        .trimIndent()
    assertThat(DescriptionChapterParser.decode(description))
      .containsExactly(
        EpisodeChapter(title = "First topic (Source)", start = 1554.seconds),
        EpisodeChapter(title = "Second topic", start = 1956.seconds),
        EpisodeChapter(title = "Third topic", start = 2472.seconds),
        EpisodeChapter(title = "Listener questions", start = 3962.seconds),
      )
  }

  @Test
  fun `a subtopic at the same time keeps the first title and later chapters`() {
    val description = "0:00 Intro\n2:00 News\n(02:00) First story\n4:00 Review\n5:00 Outro"
    assertThat(DescriptionChapterParser.decode(description))
      .containsExactly(
        EpisodeChapter(title = "Intro", start = 0.seconds),
        EpisodeChapter(title = "News", start = 120.seconds),
        EpisodeChapter(title = "Review", start = 240.seconds),
        EpisodeChapter(title = "Outro", start = 300.seconds),
      )
  }

  @Test
  fun `ranges on separate lines can leave a gap in the timeline`() {
    val description = "Start (0:00-2:00)\n\nFirst game (3:00-4:00)\nSecond game (4:00-5:00)"
    assertThat(DescriptionChapterParser.decode(description))
      .containsExactly(
        EpisodeChapter(title = "Start", start = 0.seconds, end = 120.seconds),
        EpisodeChapter(title = "First game", start = 180.seconds, end = 240.seconds),
        EpisodeChapter(title = "Second game", start = 240.seconds, end = 300.seconds),
      )
  }

  @Test
  fun `time ranges after each topic retain their exclusive ends`() {
    val description =
      """
      Topics
      Intro (00:00:00-00:05:00). Recap (00:05:00-00:32:15).

      Predictions (00:32:15–01:15:00). Subscribe for more.
      """
        .trimIndent()
    assertThat(DescriptionChapterParser.decode(description))
      .containsExactly(
        EpisodeChapter(title = "Intro", start = 0.seconds, end = 300.seconds),
        EpisodeChapter(title = "Recap", start = 300.seconds, end = 1935.seconds),
        EpisodeChapter(title = "Predictions", start = 1935.seconds, end = 4500.seconds),
      )
  }

  @Test
  fun `isolated times schedules and invalid outlines do not enable chapters`() {
    for (notes in
      listOf(
        "0:00 Start\n5:00 End",
        "9:00 Breakfast\n10:00 Talk\n11:00 Lunch",
        "0:00 Start\n4:60 Invalid\n6:00 End",
        "0:00 Intro\n5:00 Recap\n4:00 Closing",
        "0:00 Intro\n5:00 Recap\nOther links\n6:00 Closing",
        "0:00 Intro\n5:00 Recap\n5:00 Duplicate",
        "1. News (2:00)\n3. Review (4:00)\n4. End (5:00)",
        "1. News (2:00)\n2. Review (4:00)\n3. End (3:00)",
        "1. News (2:00)\n2. Review (4:00)\n- End (5:00)",
        "First news (10:00), then reviews (20:00) and questions (30:00).",
        "Start (0:00-2:00)\nNews (1:30-3:00)\nClosing (3:00-4:00)",
        "Start (1:00-2:00)\nNews (2:00-3:00)\nClosing (3:00-4:00)",
        "Intro (0:00-1:00). Recap (1:10-3:00). End (3:00-5:00)",
      )) {
      assertThat(DescriptionChapterParser.decode(notes)).isEmpty()
    }
  }
}
