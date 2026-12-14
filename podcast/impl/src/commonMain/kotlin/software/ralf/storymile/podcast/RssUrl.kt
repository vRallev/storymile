package software.ralf.storymile.podcast

import io.ktor.http.URLBuilder
import io.ktor.http.URLParserException
import io.ktor.http.URLProtocol
import io.ktor.http.takeFrom

object RssUrl {
  fun normalize(url: String): String? = normalize(url, parsed = null)

  private fun normalize(url: String, parsed: URLBuilder?): String? {
    if (!hasWebPrefix(url) || url.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) {
      return null
    }
    return parse {
      val builder = parsed ?: URLBuilder().takeFrom(url)
      if (
        builder.host.isBlank() ||
          builder.user != null ||
          builder.password != null ||
          (builder.protocol != URLProtocol.HTTP && builder.protocol != URLProtocol.HTTPS)
      ) {
        return@parse null
      }
      builder.fragment = ""
      // Most enclosure and artwork paths are already normalized.
      val segments = builder.encodedPathSegments
      if ("." in segments || ".." in segments) {
        builder.encodedPathSegments = removeDotSegments(segments)
      }
      builder.buildString()
    }
  }

  private fun hasWebPrefix(url: String): Boolean {
    val prefix =
      when {
        url.startsWith("https://", ignoreCase = true) -> "https://"
        url.startsWith("http://", ignoreCase = true) -> "http://"
        else -> return false
      }
    return url.getOrNull(prefix.length) != '/'
  }

  fun resolve(baseUrl: String, reference: String): String? {
    val target = reference.trim()
    // Absolute references are validated by normalize.
    if (target.firstOrNull { it == ':' || it == '/' || it == '?' || it == '#' } == ':') {
      return normalize(target)
    }
    if (target.isEmpty() || target.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) {
      return null
    }
    return parse {
      val builder = URLBuilder().takeFrom(baseUrl)
      if (!target.startsWith('#')) {
        builder.parameters.clear()
        builder.trailingQuery = false
      }
      builder.fragment = ""
      builder.takeFrom(target)
      normalize(url = builder.buildString(), parsed = builder)
    }
  }

  private inline fun parse(block: () -> String?): String? =
    try {
      block()
    } catch (_: URLParserException) {
      null
    } catch (_: IllegalArgumentException) {
      null
    }

  private fun removeDotSegments(segments: List<String>): List<String> {
    val result = mutableListOf<String>()
    segments.forEachIndexed { index, segment ->
      when (segment) {
        ".",
        ".." -> {
          if (segment == ".." && (result.size > 1 || result.lastOrNull()?.isNotEmpty() == true)) {
            result.removeAt(result.lastIndex)
          }
          if (index == segments.lastIndex) {
            result.add("")
          }
        }
        else -> result.add(segment)
      }
    }
    return result
  }
}
