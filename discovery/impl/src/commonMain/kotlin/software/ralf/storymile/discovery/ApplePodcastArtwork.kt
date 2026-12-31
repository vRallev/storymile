package software.ralf.storymile.discovery

internal object ApplePodcastArtwork {
  private const val CDN_PREFIX = "https://is"
  private val resizedArtwork =
    Regex(
      """^(https?://(?:[a-z0-9-]+\.)*mzstatic\.com/[^?#]*/)(\d+)x(\d+)(bb\.(?:jpg|jpeg|png|webp))([?#].*)?$""",
      RegexOption.IGNORE_CASE,
    )

  fun highResolutionUrl(url: String): String {
    if (isStandardThumbnail(url)) {
      return url.substringBeforeLast('/') +
        if (url.endsWith(".png")) "/1200x1200bb.png" else "/1200x1200bb.jpg"
    }
    val match = resizedArtwork.matchEntire(url) ?: return url
    val width = match.groupValues[2].toIntOrNull() ?: return url
    val height = match.groupValues[3].toIntOrNull() ?: return url
    if (width != height || width <= 0 || width >= 1200) {
      return url
    }

    // Request enough detail for cards and high-density previews.
    return "${match.groupValues[1]}1200x1200${match.groupValues[4]}${match.groupValues[5]}"
  }

  /** Signed URLs and nonstandard sizes require the general matcher to preserve all URL parts. */
  private fun isStandardThumbnail(url: String): Boolean =
    (url.endsWith("/600x600bb.jpg") ||
      url.endsWith("/100x100bb.jpg") ||
      url.endsWith("/170x170bb.jpg") ||
      url.endsWith("/170x170bb.png")) &&
      url.startsWith(CDN_PREFIX) &&
      url.startsWith("-ssl.mzstatic.com/image/thumb/", startIndex = CDN_PREFIX.length + 1) &&
      url[CDN_PREFIX.length] in '0'..'9' &&
      '?' !in url &&
      '#' !in url
}
