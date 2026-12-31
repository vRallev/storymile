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
  private val joinedMarker = Regex("""(\S)(\($TIME\) )""")
  private val topic = Regex("""([0-9]+\.|-) (.+) \(($TIME)\)""")
  private val range = Regex("""\(($TIME) *[-–—] *($TIME)\)""")

  /** Require three ordered entries. Only explicitly numbered topics may start after zero. */
  fun decode(description: String?): List<EpisodeChapter> {
    // Avoid parsing HTML when neither a zero timestamp nor a numbered list is possible.
    if (description == null || ("0:00" !in description && "1." !in description)) {
      return emptyList()
    }
    val text = HtmlDescription.plainText(description) ?: return emptyList()
    // Joined markers, time ranges and numbered topics all require an opening parenthesis.
    if ('(' !in text) {
      return outline(text)
    }
    val lines = text.replace(joinedMarker, "$1\n$2")
    return outline(lines).ifEmpty { ranges(text) }.ifEmpty { numberedTopics(text) }
  }

  /** Each line starts with a timestamp and ends with the chapter title. */
  private fun outline(text: String): List<EpisodeChapter> {
    val chapters = mutableListOf<EpisodeChapter>()
    for (line in text.lineSequence().filter { it.isNotBlank() }) {
      val match = marker.matchEntire(line)
      val start = match?.groupValues?.get(1)?.time()
      val previous = chapters.lastOrNull()?.start
      if (start != null && start == previous) {
        // A heading and its first subtopic can share a start. Keep the heading as the seek target.
        continue
      }
      if (start == null || (previous != null && start < previous)) {
        // Surrounding prose ends an outline. Never stitch unrelated timestamps together.
        if (chapters.size >= MIN_CHAPTERS) {
          return chapters
        }
        chapters.clear()
      }
      if (start != null && (chapters.isNotEmpty() || start == Duration.ZERO)) {
        chapters += EpisodeChapter(title = match.groupValues[2], start = start)
      }
    }
    return chapters.takeIf { it.size >= MIN_CHAPTERS }.orEmpty()
  }

  /** Preserve gaps between lines, but require adjacent ranges within a paragraph. */
  private fun ranges(text: String): List<EpisodeChapter> {
    val chapters = mutableListOf<EpisodeChapter>()
    var offset = 0
    var previousEnd = Duration.ZERO
    for (match in range.findAll(text)) {
      val start = match.groupValues[1].time()
      val end = match.groupValues[2].time()
      val beforeRange = text.substring(offset, match.range.first)
      if (start < previousEnd || end <= start) {
        return emptyList()
      }
      if (start > previousEnd && (chapters.isEmpty() || '\n' !in beforeRange)) {
        return emptyList()
      }
      // Strip the period after the previous range and any heading on a separate line.
      val title = beforeRange.trim().substringAfterLast('\n').trimStart('.', ' ')
      if (title.isBlank()) {
        return emptyList()
      }
      chapters += EpisodeChapter(title = title, start = start, end = end)
      previousEnd = end
      offset = match.range.last + 1
    }
    return chapters.takeIf { it.size >= MIN_CHAPTERS }.orEmpty()
  }

  /** Recognize lists such as "1. First story (25:54)" without inventing an intro at zero. */
  private fun numberedTopics(text: String): List<EpisodeChapter> {
    val chapters = mutableListOf<EpisodeChapter>()
    for (line in text.lineSequence().filter { it.isNotBlank() }) {
      val chapter = numberedTopic(line, chapters.size)
      if (chapter != null && (chapters.isEmpty() || chapter.start > chapters.last().start)) {
        chapters += chapter
      } else if (chapters.isNotEmpty()) {
        break
      }
    }
    return chapters.takeIf { it.size >= MIN_CHAPTERS }.orEmpty()
  }

  private fun numberedTopic(line: String, index: Int): EpisodeChapter? {
    val (prefix, title, clock) = topic.matchEntire(line)?.destructured ?: return null
    // A bonus segment can follow a complete numbered list.
    val bonus = prefix == "-" && index >= MIN_CHAPTERS
    if (!bonus && prefix != "${index + 1}.") {
      return null
    }
    return EpisodeChapter(title = title, start = clock.time())
  }

  /**
   * The patterns validate the digits and separators. Ignore any enclosing brackets or parentheses.
   */
  private fun String.time(): Duration {
    var total = 0
    var part = 0
    for (char in this) {
      if (char == ':') {
        total = (total + part) * 60
        part = 0
      } else if (char in '0'..'9') {
        part = part * 10 + (char - '0')
      }
    }
    return (total + part).seconds
  }
}
