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
        "Intro (0:00-1:00). Recap (1:10-3:00). End (3:00-5:00)",
      )) {
      assertThat(DescriptionChapterParser.decode(notes)).isEmpty()
    }
  }
}
