package software.ralf.storymile.discovery

import app.cash.turbine.test
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isSameInstanceAs
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.createGraphFactory
import kotlin.test.Test
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import software.ralf.storymile.discovery.PodcastDiscoveryRepository.State
import software.ralf.storymile.http.HttpClient
import software.ralf.storymile.http.HttpResponse
import software.ralf.storymile.http.testing.FakeHttpClient
import software.ralf.storymile.podcast.PodcastFeedRepository
import software.ralf.storymile.podcast.testing.TestPodcastFeeds
import software.ralf.storymile.util.Device
import software.ralf.storymile.util.testing.FakeDevice

class PodcastDiscoveryInjectionTest {
  @Test
  fun `repository cache is shared within a graph and resets in a new app session`() = runTest {
    val client = FakeHttpClient(body = """{"feed":{"entry":[]}}""")
    val graph = graph(client)
    val repository: PodcastDiscoveryRepository = graph.repository

    assertThat(graph.repository).isSameInstanceAs(repository)
    repository.popular.test {
      assertThat(awaitItem()).isEqualTo(State.Loading)
      assertThat(awaitItem()).isEqualTo(State.Success(emptyList()))
    }
    graph.repository.popular.test {
      assertThat(awaitItem()).isEqualTo(State.Success(emptyList()))
    }
    assertThat(client.requests.size).isEqualTo(1)

    graph(client).repository.popular.test {
      assertThat(awaitItem()).isEqualTo(State.Loading)
      assertThat(awaitItem()).isEqualTo(State.Success(emptyList()))
    }
    assertThat(client.requests.size).isEqualTo(2)
  }

  @Test
  fun `default graph binding uses the Apple catalog`() = runTest {
    val client = FakeHttpClient(body = """{"results":[]}""")
    val service: PodcastDiscoveryService = graph(client).service

    assertThat(service.search("science")).isEqualTo(HttpResponse.Success(emptyList()))
    val request = client.requests.single()
    assertThat(request.url).isEqualTo("https://itunes.apple.com/search")
    assertThat(request.parameters["country"]).isEqualTo("DE")
  }

  private fun TestScope.graph(client: HttpClient): Graph =
    createGraphFactory<Graph.Factory>()
      .create(
        client = client,
        device = FakeDevice("DE"),
        coroutineScope = backgroundScope,
        feeds = TestPodcastFeeds(),
      )

  @DependencyGraph(AppScope::class)
  interface Graph {
    val service: PodcastDiscoveryService
    val repository: PodcastDiscoveryRepository

    @DependencyGraph.Factory
    fun interface Factory {
      fun create(
        @Provides client: HttpClient,
        @Provides device: Device,
        @Provides @ForScope(AppScope::class) coroutineScope: CoroutineScope,
        @Provides feeds: PodcastFeedRepository,
      ): Graph
    }
  }
}
