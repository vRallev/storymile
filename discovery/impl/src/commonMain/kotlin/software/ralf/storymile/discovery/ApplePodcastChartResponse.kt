package software.ralf.storymile.discovery

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import software.ralf.storymile.util.HtmlDescription

internal object ApplePodcastChartResponse {
  fun decode(body: String): List<DiscoveredPodcast> =
    applePodcastJson.decodeFromString<Response>(body).feed.entry.map { it.toPodcast() }

  @Serializable private data class Response(val feed: Feed)

  @Serializable private data class Feed(val entry: List<Podcast>)

  @Serializable
  private data class Podcast(
    val id: Identifier,
    @SerialName("im:name") val title: Label,
    @SerialName("im:artist") val author: Label? = null,
    @SerialName("im:image") val images: List<Image>? = null,
    val summary: Label? = null,
  ) {
    fun toPodcast(): DiscoveredPodcast {
      val podcastId = id.attributes.id
      require(podcastId.toLongOrNull()?.let { it > 0 } == true) {
        "Missing or invalid podcast ID."
      }
      require(title.label.isNotBlank()) { "Missing podcast title." }
      return DiscoveredPodcast(
        id = podcastId,
        title = title.label,
        author = author?.label.nonBlank(),
        feedUrl = null,
        artworkUrl = largestArtwork()?.let { ApplePodcastArtwork.highResolutionUrl(it) },
        catalogUrl = id.label.nonBlank(),
        description = HtmlDescription.plainText(summary?.label),
      )
    }

    /** Prefer the first nonblank image at the largest height. Missing heights count as zero. */
    private fun largestArtwork(): String? {
      var artwork: String? = null
      var largestHeight = 0
      for (image in images.orEmpty()) {
        if (image.label.isBlank()) {
          continue
        }
        val height = image.attributes.height.toIntOrNull() ?: 0
        if (artwork == null || height > largestHeight) {
          artwork = image.label
          largestHeight = height
        }
      }
      return artwork
    }
  }

  @Serializable private data class Label(val label: String)

  // Decode only the fields used for identity and ranking. A chart has several images per show.
  @Serializable
  private data class Identifier(val attributes: IdentifierAttributes, val label: String? = null)

  @Serializable private data class IdentifierAttributes(@SerialName("im:id") val id: String)

  @Serializable
  private data class Image(val label: String, val attributes: ImageAttributes = ImageAttributes())

  @Serializable private data class ImageAttributes(val height: String = "")
}
