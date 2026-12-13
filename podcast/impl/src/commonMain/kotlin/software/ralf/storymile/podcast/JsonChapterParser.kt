package software.ralf.storymile.podcast

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/** Decodes Podcasting 2.0 markers independently so one bad entry cannot hide the others. */
internal object JsonChapterParser {
  fun decode(body: String, url: String): List<EpisodeChapter> {
    require(body.length <= 1_000_000) { "The chapter document is too large." }
    val document = Json.parseToJsonElement(body) as? JsonObject
    val markers = requireNotNull(document?.get("chapters") as? JsonArray)
    // A silent marker can change artwork but must not appear as a jump target.
    val visible = markers.filterNot {
      ((it as? JsonObject)?.get("toc") as? JsonPrimitive)?.booleanOrNull == false
    }
    val chapters = visible.mapNotNull { (it as? JsonObject)?.chapter(url) }
    // An empty list removes old chapters. A malformed response preserves them.
    require(visible.isEmpty() || chapters.isNotEmpty()) { "Missing chapter start times." }
    return chapters.distinctBy { it.start }.sortedBy { it.start }
  }

  private fun JsonObject.chapter(baseUrl: String): EpisodeChapter? {
    val start = get("startTime").time() ?: return null
    return EpisodeChapter(
      title = get("title").text(),
      start = start,
      end = get("endTime").time()?.takeIf { it > start },
      artworkUrl = get("img").text()?.let { RssUrl.resolve(baseUrl = baseUrl, reference = it) },
      link = get("url").text()?.let { RssUrl.resolve(baseUrl = baseUrl, reference = it) },
    )
  }

  private fun JsonElement?.text(): String? =
    (this as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }

  private fun JsonElement?.time(): Duration? {
    val value = (this as? JsonPrimitive)?.doubleOrNull ?: return null
    if (!value.isFinite() || value < 0 || value >= Int.MAX_VALUE + 1.0) {
      return null
    }
    return value.seconds.inWholeMilliseconds.milliseconds
  }
}
