package software.ralf.storymile.podcast

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import nl.adaptivity.xmlutil.EventType
import nl.adaptivity.xmlutil.ExperimentalXmlUtilApi
import nl.adaptivity.xmlutil.XmlException
import nl.adaptivity.xmlutil.XmlReader
import nl.adaptivity.xmlutil.core.KtXmlReader

@OptIn(ExperimentalXmlUtilApi::class)
internal class RssFeedParser {
  fun decode(xml: String, feedUrl: String): PodcastFeed {
    require(xml.length <= 10_000_000) { "The RSS document is too large." }
    rejectDocumentTypes(xml)
    val reader = KtXmlReader(xml, expandEntities = true)
    try {
      var feed: PodcastFeed? = null
      while (reader.hasNext()) {
        when (reader.nextChecked()) {
          EventType.START_ELEMENT -> {
            require(feed == null && reader.matches("rss")) { "Expected one RSS document." }
            require(reader.getAttributeValue(null, "version") == "2.0") {
              "Expected RSS version 2.0."
            }
            reader.readChildren {
              if (reader.matches("channel")) {
                require(feed == null) { "Expected one RSS channel." }
                feed = reader.readChannel(feedUrl)
              } else {
                reader.skipElement()
              }
            }
          }
          EventType.TEXT,
          EventType.CDSECT -> {
            require(reader.text.isBlank()) { "Unexpected content outside the RSS document." }
          }
          else -> Unit
        }
      }
      return requireNotNull(feed) { "The RSS channel is missing." }
    } catch (exception: XmlException) {
      throw IllegalArgumentException("The RSS document is invalid.", exception)
    } finally {
      reader.close()
    }
  }

  private fun XmlReader.readChannel(feedUrl: String): PodcastFeed {
    val metadata = Metadata()
    val artwork = ArtworkResolver(feedUrl)
    val episodes = mutableMapOf<String, PodcastEpisode>()
    var link: String? = null
    readChildren {
      when {
        matches("item") -> {
          val episode = readEpisode(feedUrl, artwork)
          if (episode != null && episode.id !in episodes) {
            episodes[episode.id] = episode
          }
        }
        matches("link") -> {
          val value = RssUrl.resolve(feedUrl, readText())
          link = link ?: value
        }
        !readMetadata(metadata, artwork) -> skipElement()
      }
    }
    return PodcastFeed(
      feedUrl = feedUrl,
      title = requireNotNull(metadata.title) { "The RSS channel title is missing." },
      description = metadata.description(),
      author = metadata.author,
      artworkUrl = metadata.artworkUrl,
      link = link,
      episodes =
        episodes.values.withChannelMetadata(
          metadata = metadata,
          feedUrl = feedUrl,
          channelLink = link,
        ),
    )
  }

  /** Apply channel defaults after reading all items, including any late channel link. */
  private fun Collection<PodcastEpisode>.withChannelMetadata(
    metadata: Metadata,
    feedUrl: String,
    channelLink: String?,
  ): List<PodcastEpisode> {
    // Count each playable episode once. A page shared with the channel or feed is also ambiguous.
    val pages = asSequence().mapNotNull { it.link } + listOfNotNull(feedUrl, channelLink)
    val pageCounts = pages.groupingBy { it.pageKey() }.eachCount()
    return map { episode ->
      val author = episode.author ?: metadata.author
      val artworkUrl = episode.artworkUrl ?: metadata.artworkUrl
      val link = episode.link?.takeIf { pageCounts[it.pageKey()] == 1 }
      if (author == episode.author && artworkUrl == episode.artworkUrl && link == episode.link) {
        episode
      } else {
        episode.copy(author = author, artworkUrl = artworkUrl, link = link)
      }
    }
  }

  /**
   * Compare HTTP(S) pages across schemes, host case and trailing slashes. Keep episode selectors.
   */
  private fun String.pageKey(): String {
    val page = substringAfter("://")
    val hostAndPath = page.substringBefore('?').substringBefore('#')
    val host = hostAndPath.substringBefore('/')
    val path = hostAndPath.substring(host.length).trimEnd('/')
    return host.lowercase() + path + page.substring(hostAndPath.length)
  }

  private fun XmlReader.readEpisode(feedUrl: String, artwork: ArtworkResolver): PodcastEpisode? {
    val metadata = Metadata()
    var id: String? = null
    var publishedAt: String? = null
    var duration: Duration? = null
    var enclosure: PodcastEnclosure? = null
    readChildren {
      when {
        matches("guid") -> id = readText().nonBlank() ?: id
        matches("pubDate") -> publishedAt = readText().nonBlank() ?: publishedAt
        matches("duration", ITUNES_NAMESPACE) -> duration = readText().duration() ?: duration
        matches("enclosure") -> {
          val value = readEnclosure(feedUrl)
          enclosure = enclosure ?: value
        }
        else -> readEpisodeMetadata(metadata = metadata, feedUrl = feedUrl, artwork = artwork)
      }
    }
    val media = enclosure ?: return null
    return PodcastEpisode(
      id = id ?: media.url,
      title = metadata.title ?: return null,
      description = metadata.description(),
      author = metadata.author,
      artworkUrl = metadata.artworkUrl,
      publishedAt = publishedAt,
      duration = duration,
      enclosure = media,
      chapters = metadata.chapters.orEmpty(),
      chaptersUrl = metadata.chaptersUrl,
      link = metadata.link,
    )
  }

  /** Read item-specific links and chapters before the fields shared with the channel. */
  private fun XmlReader.readEpisodeMetadata(
    metadata: Metadata,
    feedUrl: String,
    artwork: ArtworkResolver,
  ) {
    when {
      matches("link") -> {
        val page = readEpisodeLink(feedUrl)
        metadata.link = metadata.link ?: page
      }
      localName == "chapters" -> readChapterMetadata(metadata, feedUrl)
      !readMetadata(metadata, artwork) -> skipElement()
    }
  }

  /** Keep page anchors that identify an episode. Never share a link back to the feed itself. */
  private fun XmlReader.readEpisodeLink(feedUrl: String): String? {
    val reference = readText().trim()
    val url = RssUrl.resolve(baseUrl = feedUrl, reference = reference) ?: return null
    if (url == feedUrl) {
      return null
    }
    // RSS resource URLs omit fragments, but some publishers use them for page navigation.
    val fragment = reference.indexOf('#')
    return if (fragment in 1 until reference.lastIndex) url + reference.substring(fragment) else url
  }

  /** A single item can supply both inline markers and a link to the same chapters. */
  private fun XmlReader.readChapterMetadata(metadata: Metadata, feedUrl: String) {
    if (namespaceURI == PODLOVE_NAMESPACE && metadata.chapters == null) {
      metadata.chapters = readChapters(feedUrl)
      return
    }
    if (namespaceURI in podcastNamespaces && metadata.chaptersUrl == null) {
      val type = getAttributeValue(null, "type")?.substringBefore(';')?.trim()?.lowercase()
      if (type == "application/json+chapters" || type == "application/json") {
        metadata.chaptersUrl = attributeUrl(name = "url", feedUrl = feedUrl)
      }
    }
    skipElement()
  }

  /** Keep the first valid marker at each time, even if the feed lists them out of order. */
  private fun XmlReader.readChapters(feedUrl: String): List<EpisodeChapter> {
    val chapters = mutableListOf<EpisodeChapter>()
    readChildren(ignoreText = true) {
      if (matches(name = "chapter", namespace = PODLOVE_NAMESPACE)) {
        val start = getAttributeValue(null, "start")?.chapterStart()
        val title = getAttributeValue(null, "title")?.nonBlank()
        if (start != null && title != null) {
          chapters +=
            EpisodeChapter(
              title = title,
              start = start,
              artworkUrl = attributeUrl(name = "image", feedUrl = feedUrl),
              link = attributeUrl(name = "href", feedUrl = feedUrl),
            )
        }
      }
      skipElement()
    }
    return chapters.inPlaybackOrder()
  }

  private fun XmlReader.attributeUrl(name: String, feedUrl: String): String? =
    getAttributeValue(null, name)?.let { RssUrl.resolve(baseUrl = feedUrl, reference = it) }

  /** Podlove accepts the same clock formats as iTunes with optional fractional seconds. */
  private fun String.chapterStart(): Duration? {
    val value = trim()
    val dot = value.indexOf('.')
    val whole = if (dot < 0) value else value.substring(0, dot)
    val seconds = whole.duration() ?: return null
    // The player displays chapter times in whole seconds.
    if (seconds.inWholeSeconds > Int.MAX_VALUE) {
      return null
    }
    if (dot < 0) {
      return seconds
    }
    if (dot == value.lastIndex) {
      return null
    }
    // Validate every digit, keeping only the player's millisecond precision.
    var millis = 0
    var scale = 100
    for (index in dot + 1 until value.length) {
      val digit = value[index] - '0'
      if (digit !in 0..9) {
        return null
      }
      millis += digit * scale
      scale /= 10
    }
    return seconds + millis.milliseconds
  }

  private fun XmlReader.readEnclosure(feedUrl: String): PodcastEnclosure? {
    val url = getAttributeValue(null, "url")?.let { RssUrl.resolve(feedUrl, it) }
    val enclosure = url?.let {
      PodcastEnclosure(
        url = it,
        type = getAttributeValue(null, "type")?.nonBlank(),
        length = getAttributeValue(null, "length")?.trim()?.toLongOrNull()?.takeIf { it >= 0 },
      )
    }
    skipElement()
    return enclosure
  }

  private fun XmlReader.readMetadata(metadata: Metadata, artwork: ArtworkResolver): Boolean {
    when {
      matches("title") -> metadata.title = readText().nonBlank() ?: metadata.title
      matches("author", ITUNES_NAMESPACE) ->
        metadata.itunesAuthor = readText().nonBlank() ?: metadata.itunesAuthor
      matches("author") || matches("managingEditor") ->
        metadata.rssAuthor = readText().nonBlank() ?: metadata.rssAuthor
      else -> return readDescription(metadata) || readArtwork(metadata, artwork)
    }
    return true
  }

  private fun XmlReader.readDescription(metadata: Metadata): Boolean {
    when {
      matches("description") -> metadata.description = readText().nonBlank() ?: metadata.description
      matches("encoded", CONTENT_NAMESPACE) ->
        metadata.content = readText().nonBlank() ?: metadata.content
      matches("summary", ITUNES_NAMESPACE) ->
        metadata.summary = readText().nonBlank() ?: metadata.summary
      else -> return false
    }
    return true
  }

  private fun XmlReader.readArtwork(metadata: Metadata, artwork: ArtworkResolver): Boolean {
    when {
      matches("image", ITUNES_NAMESPACE) -> {
        metadata.itunesArtworkUrl =
          getAttributeValue(null, "href")?.let { artwork.resolve(it) } ?: metadata.itunesArtworkUrl
        skipElement()
      }
      matches("image") -> {
        readChildren {
          if (matches("url")) {
            metadata.rssArtworkUrl = artwork.resolve(readText()) ?: metadata.rssArtworkUrl
          } else {
            skipElement()
          }
        }
      }
      else -> return false
    }
    return true
  }

  private fun XmlReader.readChildren(ignoreText: Boolean = false, readChild: () -> Unit) {
    while (hasNext()) {
      when (nextChecked()) {
        EventType.START_ELEMENT -> readChild()
        EventType.END_ELEMENT -> return
        EventType.TEXT,
        EventType.CDSECT -> {
          require(ignoreText || text.isBlank()) { "Unexpected text in an RSS container." }
        }
        else -> Unit
      }
    }
    throw IllegalArgumentException("The RSS document is incomplete.")
  }

  /** Join all text inside the element, including nested text and CDATA. */
  private fun XmlReader.readText(): String {
    val startDepth = depth
    var first: String? = null
    var joined: StringBuilder? = null
    while (hasNext()) {
      when (nextChecked()) {
        EventType.TEXT,
        EventType.CDSECT,
        EventType.IGNORABLE_WHITESPACE -> {
          // Most fields are a single chunk. Copy the text only if another chunk follows.
          if (first == null) {
            first = text
          } else {
            joined = (joined ?: StringBuilder(first)).append(text)
          }
        }
        EventType.END_ELEMENT -> {
          if (depth == startDepth) {
            return joined?.toString() ?: first.orEmpty()
          }
        }
        else -> Unit
      }
    }
    throw IllegalArgumentException("The RSS element is incomplete.")
  }

  private fun XmlReader.skipElement() {
    val startDepth = depth
    while (hasNext()) {
      if (nextChecked() == EventType.END_ELEMENT && depth == startDepth) {
        return
      }
    }
    throw IllegalArgumentException("The RSS element is incomplete.")
  }

  private fun XmlReader.nextChecked(): EventType {
    val event =
      try {
        next()
      } catch (exception: IllegalStateException) {
        // Xmlutil 1.0.2 throws this buffer error for bare text at EOF.
        if (exception.message != "Unexpected EOF") {
          throw exception
        }
        throw IllegalArgumentException("The RSS document is incomplete.", exception)
      }
    require(event != EventType.DOCDECL) { "RSS document types are not supported." }
    require(depth <= 64) { "The RSS document is nested too deeply." }
    return event
  }

  private fun XmlReader.matches(name: String, namespace: String = ""): Boolean =
    localName == name && namespaceURI == namespace

  private fun String.nonBlank(): String? = trim().takeIf { it.isNotEmpty() }

  private fun String.duration(): Duration? {
    // Read up to three fields in place. Long feeds can contain thousands of chapter times.
    val value = trim()
    var seconds = 0L
    var index = 0
    repeat(3) { field ->
      val start = index
      var part = 0L
      while (index < value.length && value[index] != ':') {
        val digit = value[index] - '0'
        if (digit !in 0..9 || part > (Long.MAX_VALUE - digit) / 10) {
          return null
        }
        part = part * 10 + digit
        index++
      }
      if (index == start || (field > 0 && part > 59) || seconds > (Long.MAX_VALUE - part) / 60) {
        return null
      }
      seconds = seconds * 60 + part
      if (index == value.length) {
        return seconds.seconds.takeIf { it.isFinite() }
      }
      index++
    }
    return null
  }

  private fun rejectDocumentTypes(xml: String) {
    var offset = 0
    while (offset < xml.length) {
      val start = xml.indexOf('<', offset)
      if (start < 0) {
        return
      }
      val terminator =
        when {
          xml.startsWith("<!--", start) -> "-->"
          xml.startsWith("<![CDATA[", start) -> "]]>"
          xml.startsWith("<?", start) -> "?>"
          else -> null
        }
      require(!xml.startsWith("<!DOCTYPE", start)) { "RSS document types are not supported." }
      offset =
        if (terminator == null) {
          start + 1
        } else {
          val end = xml.indexOf(terminator, start + 2)
          if (end < 0) {
            return
          }
          end + terminator.length
        }
    }
  }

  private companion object {
    const val ITUNES_NAMESPACE = "http://www.itunes.com/dtds/podcast-1.0.dtd"
    const val CONTENT_NAMESPACE = "http://purl.org/rss/1.0/modules/content/"
    const val PODLOVE_NAMESPACE = "http://podlove.org/simple-chapters"
    val podcastNamespaces =
      setOf(
        "https://podcastindex.org/namespace/1.0",
        "https://github.com/Podcastindex-org/podcast-namespace/blob/main/docs/1.0.md",
      )
  }

  /** Reuse the last cover URL within one channel. Relative links depend on its feed URL. */
  private class ArtworkResolver(private val feedUrl: String) {
    private var previous: String? = null
    private var url: String? = null

    fun resolve(reference: String): String? {
      // Publishers often repeat the same show artwork on every episode.
      if (reference != previous) {
        url = RssUrl.resolve(baseUrl = feedUrl, reference = reference)
        previous = reference
      }
      return url
    }
  }

  private class Metadata {
    var title: String? = null
    var description: String? = null
    var content: String? = null
    var summary: String? = null
    var itunesAuthor: String? = null
    var rssAuthor: String? = null
    var itunesArtworkUrl: String? = null
    var rssArtworkUrl: String? = null
    var link: String? = null
    var chapters: List<EpisodeChapter>? = null
    var chaptersUrl: String? = null

    val author: String?
      get() = itunesAuthor ?: rssAuthor

    val artworkUrl: String?
      get() = itunesArtworkUrl ?: rssArtworkUrl

    fun description(): String? = description ?: content ?: summary
  }
}
