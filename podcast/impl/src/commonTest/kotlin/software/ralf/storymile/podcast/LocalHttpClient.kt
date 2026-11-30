package software.ralf.storymile.podcast

import software.ralf.storymile.http.HttpClient
import software.ralf.storymile.http.HttpResponse

internal class LocalHttpClient(
  private val body: String =
    """
    <rss version="2.0"><channel>
      <title>Feed Result</title><description>A show about science.</description>
      <item><title>First episode</title><enclosure url="https://media.test/first.mp3" type="audio/mpeg" /></item>
    </channel></rss>
    """
      .trimIndent(),
  private val responses: Map<String, HttpResponse<Nothing>> = emptyMap(),
  private val failure: Throwable? = null,
) : HttpClient {
  val requestedUrls = mutableListOf<String>()
  val requestedParameters = mutableListOf<Map<String, String>>()

  override suspend fun <T : Any> get(
    url: String,
    parameters: Map<String, String>,
    retryUncompressed: Boolean,
    decode: (String) -> T,
  ): HttpResponse<T> {
    requestedUrls += url
    requestedParameters += parameters
    failure?.let { throw it }
    // The canned responses match the URL before a caller appends any query parameters.
    if (parameters.isEmpty()) {
      responses[url]?.let {
        return it
      }
    }
    return try {
      HttpResponse.Success(decode(body), statusCode = 200)
    } catch (exception: IllegalArgumentException) {
      HttpResponse.Error.Decoding(exception)
    }
  }

  override suspend fun getStream(
    url: String,
    start: Long?,
    endInclusive: Long?,
    onResponse: suspend (HttpClient.StreamResponse) -> Unit,
  ) {
    error("Unexpected streaming request in the text client test.")
  }
}
