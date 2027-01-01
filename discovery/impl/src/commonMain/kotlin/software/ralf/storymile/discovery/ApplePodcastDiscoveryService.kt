package software.ralf.storymile.discovery

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import software.ralf.storymile.http.HttpClient
import software.ralf.storymile.http.HttpResponse
import software.ralf.storymile.util.Device

@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class ApplePodcastDiscoveryService(private val client: HttpClient, private val device: Device) :
  PodcastDiscoveryService {
  override suspend fun search(query: String): HttpResponse<List<DiscoveredPodcast>> {
    val term = query.trim()
    if (term.isEmpty()) {
      return HttpResponse.Success(emptyList())
    }
    return client.get(
      url = "https://itunes.apple.com/search",
      parameters =
        mapOf(
          "term" to term,
          "media" to "podcast",
          "entity" to "podcast",
          "country" to (device.countryCode ?: "US"),
          "limit" to "200",
        ),
      decode = { ApplePodcastSearchResponse.decode(it) },
    )
  }

  override suspend fun lookup(id: String): HttpResponse<List<DiscoveredPodcast>> =
    client.get(
      url = "https://itunes.apple.com/lookup",
      parameters = mapOf("id" to id, "entity" to "podcast", "country" to "US"),
      decode = { body -> ApplePodcastSearchResponse.decode(body).filter { it.id == id } },
    )

  override suspend fun episodeLinks(
    id: String,
    feedUrl: String,
  ): HttpResponse<Map<String, String>> =
    client.get(
      url = "https://itunes.apple.com/lookup",
      parameters =
        mapOf(
          "id" to id,
          "entity" to "podcastEpisode",
          "limit" to "200",
          "country" to (device.countryCode ?: "US"),
        ),
      decode = { ApplePodcastEpisodeResponse.decode(body = it, id = id, feedUrl = feedUrl) },
    )

  override suspend fun popular(): HttpResponse<List<DiscoveredPodcast>> =
    client.get(
      // The Marketing Tools chart feed has no CORS headers; this feed supports browser requests.
      url = "https://itunes.apple.com/us/rss/toppodcasts/limit=200/json",
      decode = { ApplePodcastChartResponse.decode(it) },
    )
}
