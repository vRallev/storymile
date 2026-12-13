package software.ralf.storymile.podcast

import software.ralf.storymile.http.HttpResponse
import software.ralf.storymile.http.testing.FakeHttpClient

/** Serves the sample feed at the end of a redirect chain or for a fresh cache-busting query. */
internal fun feedClient(
  body: String =
    """
    <rss version="2.0"><channel>
      <title>Feed Result</title><description>A show about science.</description>
      <item><title>First episode</title><enclosure url="https://media.test/first.mp3" type="audio/mpeg" /></item>
    </channel></rss>
    """
      .trimIndent(),
  responses: Map<String, HttpResponse<Nothing>> = emptyMap(),
): FakeHttpClient = FakeHttpClient { request ->
  responses[request.url]?.takeIf { request.parameters.isEmpty() } ?: HttpResponse.Success(body)
}
