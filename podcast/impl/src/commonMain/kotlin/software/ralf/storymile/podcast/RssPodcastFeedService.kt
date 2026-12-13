package software.ralf.storymile.podcast

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.ktor.http.Url
import kotlin.uuid.Uuid
import software.ralf.storymile.http.HttpClient
import software.ralf.storymile.http.HttpResponse

@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class RssPodcastFeedService(private val client: HttpClient) : PodcastFeedService {
  override suspend fun load(feedUrl: String): HttpResponse<PodcastFeed> {
    return followRssRedirects(feedUrl) { url ->
      val decode: (String) -> PodcastFeed = { RssFeedParser().decode(it, feedUrl = url) }
      val response = client.get(url = url, retryUncompressed = true, decode = decode)
      if (
        response is HttpResponse.Error.Decoding &&
          response.afterUncompressedRetry &&
          Url(url).host.equals("feeds.megaphone.fm", ignoreCase = true)
      ) {
        // A new query can bypass a corrupt cached feed. Use the canonical URL to decode it.
        return client.get(
          url = url,
          parameters = mapOf("storymile_retry" to Uuid.random().toString()),
          decode = decode,
        )
      }
      response
    }
  }
}
