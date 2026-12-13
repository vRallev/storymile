package software.ralf.storymile.podcast

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import software.ralf.storymile.util.HtmlDescription

/**
 * Recognizes publisher outlines in show notes without turning isolated timestamps into chapters.
 */
internal object DescriptionChapterParser {
  private const val MIN_CHAPTERS = 3

  // Bound the leading component and validate base-60 fields before converting to seconds.
  private const val TIME = """[0-9]{1,3}:[0-5][0-9](?::[0-5][0-9])?"""
  private val marker = Regex("""(\($TIME\)|\[$TIME\]|$TIME)(?: *[-–—|] *| +)(.+)""")
  private val range = Regex("""\(($TIME) *[-–—] *($TIME)\)""")

  /**
   * Require at least three consecutive entries starting at zero, as in Apple's chapter guidance.
   */
  fun decode(description: String?): List<EpisodeChapter> {
    // Skip HTML conversion for the many episodes with no opening timestamp.
    if (description == null || "0:00" !in description) {
      return emptyList()
    }
    val text = HtmlDescription.plainText(description) ?: return emptyList()
    return outline(text).ifEmpty { ranges(text) }
  }

  /** Each line starts with a timestamp and ends with the chapter title. */
  private fun outline(text: String): List<EpisodeChapter> {
    val chapters = mutableListOf<EpisodeChapter>()
    for (line in text.lineSequence().filter { it.isNotBlank() }) {
      val match = marker.matchEntire(line)
      val start = match?.groupValues?.get(1)?.trim('(', ')', '[', ']')?.time()
      if (start == null || (chapters.isNotEmpty() && start <= chapters.last().start)) {
        // Surrounding prose ends an outline. Never stitch unrelated timestamps together.
        if (chapters.size >= MIN_CHAPTERS) {
          break
        }
        chapters.clear()
      }
      if (start != null && (chapters.isNotEmpty() || start == Duration.ZERO)) {
        chapters += EpisodeChapter(title = match.groupValues[2], start = start)
      }
    }
    return chapters.takeIf { it.size >= MIN_CHAPTERS }.orEmpty()
  }

  /**
   * Some shows put a time range after each topic in a single paragraph. Require adjacent ranges.
   */
  private fun ranges(text: String): List<EpisodeChapter> {
    val chapters = mutableListOf<EpisodeChapter>()
    var offset = 0
    for (match in range.findAll(text)) {
      val start = match.groupValues[1].time()
      val end = match.groupValues[2].time()
      if (start != (chapters.lastOrNull()?.end ?: Duration.ZERO) || end <= start) {
        return emptyList()
      }
      // Strip the period after the previous range and any heading on a separate line.
      val title =
        text
          .substring(offset, match.range.first)
          .trim()
          .substringAfterLast('\n')
          .trimStart('.', ' ')
      if (title.isBlank()) {
        return emptyList()
      }
      chapters += EpisodeChapter(title = title, start = start, end = end)
      offset = match.range.last + 1
    }
    return chapters.takeIf { it.size >= MIN_CHAPTERS }.orEmpty()
  }

  /** Only called for the validated two- or three-part clocks above. */
  private fun String.time(): Duration =
    split(':').fold(0) { total, part -> total * 60 + part.toInt() }.seconds
}
