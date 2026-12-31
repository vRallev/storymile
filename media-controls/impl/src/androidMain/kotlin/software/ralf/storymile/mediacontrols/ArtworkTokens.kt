package software.ralf.storymile.mediacontrols

import java.util.UUID

/**
 * Gives an external browser read access to one cover without disclosing its URL. Only sources
 * published by the session can be resolved. Binder and media callbacks run on different threads.
 */
internal class ArtworkTokens {
  private val tokens = LinkedHashMap<String, String>(16, 0.75f, true)
  private val sources = mutableMapOf<String, String>()

  /** Keep the URI stable across catalog refreshes and player progress updates. */
  @Synchronized
  fun token(url: String?): String? {
    if (url == null || !isCover(url)) {
      return null
    }
    return tokens.getOrPut(url) {
      // Keep several browse screens available without retaining every show ever visited.
      if (tokens.size >= 1_024) {
        val oldest = tokens.entries.first()
        sources.remove(oldest.value)
        tokens.remove(oldest.key)
      }
      UUID.randomUUID().toString().also { sources[it] = url }
    }
  }

  /** Never interpret a token supplied by a client as a file path or network request. */
  @Synchronized fun source(token: String?): String? = sources[token]

  /** Revoke all previously issued URIs when the active profile changes. */
  @Synchronized
  fun clear() {
    sources.clear()
    tokens.clear()
  }

  private fun isCover(url: String): Boolean =
    url.startsWith("https://", ignoreCase = true) ||
      url.startsWith("http://", ignoreCase = true) ||
      // Fake mode loads packaged Compose resources. No other local files are shareable.
      (url.startsWith("file:///android_asset/composeResources/") && ".." !in url && '%' !in url)
}
