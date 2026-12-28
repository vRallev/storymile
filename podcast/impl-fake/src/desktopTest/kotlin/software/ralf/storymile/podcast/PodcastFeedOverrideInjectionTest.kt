package software.ralf.storymile.podcast

import app.cash.turbine.test
import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNull
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.createGraphFactory
import kotlin.test.Test
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import software.ralf.storymile.http.HttpClient
import software.ralf.storymile.http.HttpResponse
import software.ralf.storymile.http.testing.FakeHttpClient
import software.ralf.storymile.runtimemode.RuntimeMode
import software.ralf.storymile.runtimemode.RuntimeModeController
import software.ralf.storymile.runtimemode.testing.FakeRuntimeModeController

class PodcastFeedOverrideInjectionTest {
  @Test
  fun `graph binding requests the RSS feed in real mode`() = runTest {
    val client =
      FakeHttpClient(
        body = """<rss version="2.0"><channel><title>Feed Result</title></channel></rss>""",
      )
    val service: PodcastFeedService = graph(RuntimeMode.Real, client).service

    assertThat(service.load("https://feeds.test/show.xml"))
      .isInstanceOf<HttpResponse.Success<PodcastFeed>>()
      .transform { it.data.title }
      .isEqualTo("Feed Result")
    assertThat(client.requestedUrls).isEqualTo(listOf("https://feeds.test/show.xml"))
  }

  @Test
  fun `graph binding returns sample RSS details without a request in fake mode`() = runTest {
    val client = FakeHttpClient()
    val service: PodcastFeedService = graph(RuntimeMode.Fake, client).service

    assertThat(service.load("https://example.invalid/podcasts/science.xml"))
      .isInstanceOf<HttpResponse.Success<PodcastFeed>>()
      .transform { it.data.title }
      .isEqualTo("Small Science")
    assertThat(client.requestedUrls).isEmpty()
  }

  @Test
  fun `bundled downloads leave real mode and unknown URLs to HTTP`() = runTest {
    val url = FakePodcasts.queue.first().episode.enclosure.url
    val requests = mutableListOf<String>()
    val client =
      object : HttpClient by FakeHttpClient() {
        override suspend fun getStream(
          url: String,
          start: Long?,
          endInclusive: Long?,
          ifRange: String?,
          onResponse: suspend (HttpClient.StreamResponse) -> Unit,
        ) {
          if (url.endsWith("?other")) {
            assertThat(start).isEqualTo(10L)
            assertThat(ifRange).isEqualTo("\"v1\"")
          } else {
            assertThat(start).isNull()
            assertThat(ifRange).isNull()
          }
          assertThat(endInclusive).isNull()
          requests += url
        }
      }
    val real = graph(RuntimeMode.Real, client).audioSource
    val fake = graph(RuntimeMode.Fake, client).audioSource

    real.stream(url) {}
    fake.stream(url) { response -> assertThat(response.status).isEqualTo(200) }
    fake.stream("$url?other", EpisodeAudioSource.Resume(10, "\"v1\"")) {}
    assertThat(requests).isEqualTo(listOf(url, "$url?other"))
  }

  @Test
  fun `repository binding shares feeds from the selected service`() = runTest {
    val client = FakeHttpClient()
    val repository: PodcastFeedRepository = graph(RuntimeMode.Fake, client).repository
    repository.feed("https://example.invalid/podcasts/science.xml").test {
      assertThat(awaitItem()).isEqualTo(PodcastFeedRepository.State.Loading)
      assertThat(awaitItem())
        .isInstanceOf<PodcastFeedRepository.State.Success>()
        .transform { it.feed.title }
        .isEqualTo("Small Science")
    }
    assertThat(client.requestedUrls).isEmpty()
  }

  private fun TestScope.graph(runtimeMode: RuntimeMode, client: HttpClient): Graph =
    createGraphFactory<Graph.Factory>()
      .create(
        controller = FakeRuntimeModeController(runtimeMode),
        client = client,
        coroutineScope = backgroundScope,
      )

  @DependencyGraph(AppScope::class)
  interface Graph {
    val service: PodcastFeedService
    val repository: PodcastFeedRepository
    val audioSource: EpisodeAudioSource

    @DependencyGraph.Factory
    fun interface Factory {
      fun create(
        @Provides controller: RuntimeModeController,
        @Provides client: HttpClient,
        @Provides @ForScope(AppScope::class) coroutineScope: CoroutineScope,
      ): Graph
    }
  }
}
