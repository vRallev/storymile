package software.ralf.storymile.discovery

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import kotlin.test.Test
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import software.ralf.storymile.discovery.PodcastDiscoveryRepository.State
import software.ralf.storymile.http.HttpResponse
import software.ralf.storymile.http.testing.FakeHttpClient
import software.ralf.storymile.podcast.testing.TestPodcastFeeds
import software.ralf.storymile.util.testing.FakeDevice

class CatalogEpisodeLinksTest {
  private val feed = "https://feeds.test/show"
  private val page = "https://podcasts.apple.com/us/podcast/episode/id123?i=456&uo=4"
  private val search =
    """{"results":[
    {"collectionId":999,"collectionName":"Show","feedUrl":"https://feeds.test/other"},
    {"collectionId":123,"collectionName":"Show","feedUrl":"$feed"}
  ]}"""
  private val episode =
    """{"collectionId":123,"feedUrl":"$feed","trackId":456,
    "episodeGuid":"GUID","trackViewUrl":"$page"}"""

  @Test
  fun `episodes from discovery share one lookup and only exact GUIDs match`() = runTest {
    val client = FakeHttpClient { request ->
      if (request.url.endsWith("/search")) HttpResponse.Success(search)
      else HttpResponse.Success("""{"results":[$episode]}""")
    }
    val catalog = repository(client)
    catalog.search(query = "Show", scope = backgroundScope).first { it is State.Success }
    val match = catalog.episodeLink(feedUrl = feed, podcastTitle = "Show", guid = "GUID")
    val miss = catalog.episodeLink(feedUrl = feed, podcastTitle = "Show", guid = "guid")
    runCurrent()
    assertThat(client.requests.size).isEqualTo(1)
    observe(match, miss)
    assertThat(match.value).isEqualTo(page)
    assertThat(miss.value).isNull()
    assertThat(client.requests.size).isEqualTo(2)
    assertThat(client.requests.last().parameters)
      .isEqualTo(
        mapOf("id" to "123", "country" to "US", "entity" to "podcastEpisode", "limit" to "200"),
      )
  }

  @Test
  fun `saved shows resolve by feed even when another show has the same name`() = runTest {
    val client = FakeHttpClient { request ->
      if (request.url.endsWith("/search")) HttpResponse.Success(search)
      else HttpResponse.Success("""{"results":[$episode]}""")
    }
    val catalog = repository(client)
    val match = catalog.episodeLink(feedUrl = feed, podcastTitle = "Show", guid = "GUID")
    observe(match)
    assertThat(match.value).isEqualTo(page)
    assertThat(client.requests.map { it.parameters["term"] ?: it.parameters["id"] })
      .containsExactly("Show", "123")
    val unknown =
      catalog.episodeLink(
        feedUrl = "https://feeds.test/unknown",
        podcastTitle = "Show",
        guid = "GUID",
      )
    observe(unknown)
    assertThat(unknown.value).isNull()
    assertThat(client.requests.size).isEqualTo(3)
  }

  @Test
  fun `catalog failures leave links unavailable and allow a later retry`() = runTest {
    var failed = false
    val client = FakeHttpClient { request ->
      when {
        request.url.endsWith("/search") -> HttpResponse.Success(search)
        !failed -> {
          failed = true
          HttpResponse.Error.Http(503)
        }
        else -> HttpResponse.Success("""{"results":[$episode]}""")
      }
    }
    val catalog = repository(client)
    val first = catalog.episodeLink(feedUrl = feed, podcastTitle = "Show", guid = "GUID")
    observe(first)
    assertThat(first.value).isNull()
    val retry = catalog.episodeLink(feedUrl = feed, podcastTitle = "Show", guid = "GUID")
    observe(retry)
    assertThat(retry.value).isEqualTo(page)
    assertThat(first.value).isNull()
  }

  @Test
  fun `show pages foreign feeds ambiguous GUIDs and invalid episode selectors are excluded`() =
    runTest {
      val responses =
        listOf(
          episode.replace(oldValue = feed, newValue = "https://feeds.test/other"),
          episode.replace(oldValue = "123", newValue = "999"),
          episode.replace(oldValue = page, newValue = page.substringBefore('?')),
          episode.replace(oldValue = "i=456", newValue = "i=789"),
          episode.replace(oldValue = "apple.com", newValue = "apple.com.example.test"),
          "$episode,$episode",
        )
      for (response in responses) {
        val service: PodcastDiscoveryService =
          ApplePodcastDiscoveryService(
            client = FakeHttpClient(body = """{"results":[$response]}"""),
            device = FakeDevice(),
          )
        val result = service.episodeLinks(id = "123", feedUrl = feed)
        assertThat((result as HttpResponse.Success).data).isEmpty()
      }
    }

  private fun TestScope.repository(client: FakeHttpClient): PodcastDiscoveryRepository =
    PodcastDiscoveryRepositoryImpl(
      service = ApplePodcastDiscoveryService(client = client, device = FakeDevice()),
      feeds = TestPodcastFeeds(),
      coroutineScope = backgroundScope,
    )

  /** Start all observers before giving the catalog a chance to respond. */
  private fun TestScope.observe(vararg links: StateFlow<String?>) {
    links.forEach { link -> backgroundScope.launch { link.collect {} } }
    runCurrent()
  }
}
