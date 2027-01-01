package software.ralf.storymile.discovery

import kotlinx.serialization.Serializable

/** Extract only unambiguous episode pages from the mixed show and episode lookup response. */
internal object ApplePodcastEpisodeResponse {
  fun decode(body: String, id: String, feedUrl: String): Map<String, String> {
    val rows = applePodcastJson.decodeFromString<Response>(body).results
    val links = mutableMapOf<String, String>()
    val seen = mutableSetOf<String>()
    for (row in rows) {
      val guid = row.episodeGuid
      if (guid.isNullOrBlank() || row.collectionId?.toString() != id || row.feedUrl != feedUrl) {
        continue
      }
      // An ambiguous GUID cannot identify which page a listener intended to share.
      if (!seen.add(guid)) {
        links.remove(guid)
      } else {
        row.episodePage()?.let { links[guid] = it }
      }
    }
    return links
  }

  @Serializable private data class Response(val results: List<Row>)

  @Serializable
  private data class Row(
    val collectionId: Long? = null,
    val feedUrl: String? = null,
    val episodeGuid: String? = null,
    val trackId: Long? = null,
    val trackViewUrl: String? = null,
  ) {
    /** Apple also returns a show page. The episode selector must name this exact track. */
    fun episodePage(): String? {
      val url = trackViewUrl ?: return null
      if (trackId == null || trackId <= 0 || !url.startsWith("https://podcasts.apple.com/")) {
        return null
      }
      if (!url.substringBefore('?').endsWith("/id$collectionId") || '#' in url) return null
      val selector = url.substringAfter('?').split('&').singleOrNull { it.startsWith("i=") }
      return url.takeIf { selector == "i=$trackId" }
    }
  }
}
