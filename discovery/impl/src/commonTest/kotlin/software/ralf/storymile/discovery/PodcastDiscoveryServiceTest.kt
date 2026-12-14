package software.ralf.storymile.discovery

import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isSameInstanceAs
import kotlin.test.Test
import kotlinx.coroutines.test.runTest
import software.ralf.storymile.http.HttpResponse
import software.ralf.storymile.http.testing.FakeHttpClient
import software.ralf.storymile.util.testing.FakeDevice

class PodcastDiscoveryServiceTest {
  @Test
  fun `search trims the query and requests podcasts from the device country catalog`() = runTest {
    val client =
      FakeHttpClient(
        body = """{"results":[{"collectionId":123,"collectionName":"Catalog Result"}]}""",
      )
    val service: PodcastDiscoveryService = ApplePodcastDiscoveryService(client, FakeDevice("DE"))

    assertThat(service.search("  science & history  "))
      .isEqualTo(
        HttpResponse.Success(
          listOf(DiscoveredPodcast("123", "Catalog Result", null, null, null, null)),
        ),
      )
    val request = client.requests.single()
    assertThat(request.url).isEqualTo("https://itunes.apple.com/search")
    assertThat(request.parameters)
      .isEqualTo(
        mapOf(
          "term" to "science & history",
          "media" to "podcast",
          "entity" to "podcast",
          "country" to "DE",
          "limit" to "200",
        ),
      )
  }

  @Test
  fun `lookup resolves the requested chart ID to its feed URL`() = runTest {
    val client =
      FakeHttpClient(
        body =
          """{"results":[
      {"collectionId":123,"collectionName":"Chart Result","feedUrl":"https://feeds.test/show"},
      {"collectionId":456,"collectionName":"Another Result"}
    ]}""",
      )
    val service: PodcastDiscoveryService = ApplePodcastDiscoveryService(client, FakeDevice("DE"))
    assertThat(service.lookup("123"))
      .isEqualTo(
        HttpResponse.Success(
          listOf(
            DiscoveredPodcast("123", "Chart Result", null, "https://feeds.test/show", null, null),
          ),
        ),
      )
    val request = client.requests.single()
    assertThat(request.url).isEqualTo("https://itunes.apple.com/lookup")
    assertThat(request.parameters)
      .isEqualTo(mapOf("id" to "123", "entity" to "podcast", "country" to "US"))
    assertThat(service.lookup("789")).isEqualTo(HttpResponse.Success(emptyList()))
  }

  @Test
  fun `popular requests the top 200 podcasts from the US chart`() = runTest {
    val client =
      FakeHttpClient(
        body =
          """
          {"feed":{"entry":[{
            "id":{"attributes":{"im:id":"123"}},"im:name":{"label":"Popular Result"}
          }]}}
          """
            .trimIndent(),
      )
    val service: PodcastDiscoveryService = ApplePodcastDiscoveryService(client, FakeDevice())

    assertThat(service.popular())
      .isEqualTo(
        HttpResponse.Success(
          listOf(DiscoveredPodcast("123", "Popular Result", null, null, null, null)),
        ),
      )
    val request = client.requests.single()
    assertThat(request.url).isEqualTo("https://itunes.apple.com/us/rss/toppodcasts/limit=200/json")
    assertThat(request.parameters).isEqualTo(emptyMap())
  }

  @Test
  fun `search reads the current country and falls back to US when unavailable`() = runTest {
    val client = FakeHttpClient(body = """{"results":[]}""")
    val device = FakeDevice("CA")
    val service: PodcastDiscoveryService = ApplePodcastDiscoveryService(client, device)

    service.search("science")

    device.countryCode = "GB"
    service.search("science")

    device.countryCode = null
    service.search("science")
    assertThat(client.requests.map { it.parameters["country"] }).isEqualTo(listOf("CA", "GB", "US"))
  }

  @Test
  fun `blank queries return no podcasts without making a request`() = runTest {
    val client = FakeHttpClient()
    val service: PodcastDiscoveryService = ApplePodcastDiscoveryService(client, FakeDevice())

    assertThat(service.search(" \n\t ")).isEqualTo(HttpResponse.Success(emptyList()))
    assertThat(client.requests).isEmpty()
  }

  @Test
  fun `catalog failures reach callers unchanged`() = runTest {
    val failure = HttpResponse.Error.Http(503)
    val service: PodcastDiscoveryService =
      ApplePodcastDiscoveryService(FakeHttpClient { failure }, FakeDevice())

    assertThat(service.search("science")).isSameInstanceAs(failure)
    assertThat(service.popular()).isSameInstanceAs(failure)
    assertThat(service.lookup("123")).isSameInstanceAs(failure)
  }
}
