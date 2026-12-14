package software.ralf.storymile.util

import com.fleeksoft.ksoup.Ksoup

/** Converts HTML descriptions to readable text with paragraph and line breaks. */
object HtmlDescription {
  /** Omits hidden content, decodes HTML entities, and returns null when no text remains. */
  fun plainText(description: String?): String? {
    if (description.isNullOrBlank()) {
      return null
    }
    // Tags, entities, and tokenizer control characters need the HTML parser.
    val text =
      if (description.any { it == '<' || it == '&' || it == '\u0000' || it == '\uFFFF' }) {
        extractText(description)
      } else {
        description
      }
    // Single-line summaries often need only edge trimming.
    if ('\n' !in text && '\r' !in text && '\t' !in text && '\u00a0' !in text && "  " !in text) {
      return text.trim().takeIf { it.isNotEmpty() }
    }
    return normalize(text).takeIf { it.isNotEmpty() }
  }

  private fun normalize(text: String) =
    buildString(text.length) {
      var paragraph = false
      var next = 0
      while (next < text.length) {
        var start = next
        var end = start
        while (end < text.length && text[end] != '\r' && text[end] != '\n') {
          end++
        }
        // Treat CRLF as one break and trim the line without allocating substrings.
        next = end + if (text.startsWith("\r\n", end)) 2 else 1
        while (start < end && text[start].isWhitespace()) {
          start++
        }
        while (end > start && text[end - 1].isWhitespace()) {
          end--
        }
        if (start == end) {
          paragraph = true
          continue
        }
        if (isNotEmpty()) {
          append(if (paragraph) "\n\n" else "\n")
        }
        paragraph = false
        appendContent(text, start, end)
      }
    }

  private fun StringBuilder.appendContent(text: String, start: Int, end: Int) {
    for (index in start until end) {
      val char = text[index]
      val normalized = if (char == '\t' || char == '\u00a0') ' ' else char
      if (normalized != ' ' || lastOrNull() != ' ') {
        append(normalized)
      }
    }
  }

  private fun extractText(html: String): String {
    val body = Ksoup.parseBodyFragment(html).body()
    body.getAllElements().forEach { element ->
      if (element.isBlock()) {
        element.prependText("\n")
        element.appendText("\n")
      }
    }
    return body.wholeText()
  }
}
