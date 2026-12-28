package software.ralf.storymile.http.testing

import software.ralf.storymile.http.HttpClient
import software.ralf.storymile.http.HttpResponse

/** Records text requests and decodes successful responses with the caller's decoder. */
class FakeHttpClient(
  private val respond: (Request) -> HttpResponse<String> = { error("Unexpected GET for $it") },
) : HttpClient {
  /** Serves [body] for every request. */
  constructor(body: String) : this({ HttpResponse.Success(body) })

  /** All attempts in request order, including redirects and retries. */
  val requests: List<Request>
    field = mutableListOf<Request>()

  /** URLs as supplied by the caller, before query parameters are appended. */
  val requestedUrls: List<String>
    get() = requests.map { it.url }

  override suspend fun <T : Any> get(
    url: String,
    parameters: Map<String, String>,
    retryUncompressed: Boolean,
    decode: (String) -> T,
  ): HttpResponse<T> {
    val request = Request(url = url, parameters = parameters, retryUncompressed = retryUncompressed)
    requests += request
    return when (val response = respond(request)) {
      is HttpResponse.Error -> response
      is HttpResponse.Redirect -> response
      is HttpResponse.Success -> {
        // Only malformed response data becomes a decoding error. Let other exceptions propagate.
        try {
          HttpResponse.Success(data = decode(response.data), statusCode = response.statusCode)
        } catch (exception: IllegalArgumentException) {
          HttpResponse.Error.Decoding(exception)
        }
      }
    }
  }

  override suspend fun getStream(
    url: String,
    start: Long?,
    endInclusive: Long?,
    ifRange: String?,
    onResponse: suspend (HttpClient.StreamResponse) -> Unit,
  ) {
    error("Unexpected streaming request for $url")
  }

  /** The arguments of one text request. */
  data class Request(
    val url: String,
    val parameters: Map<String, String>,
    val retryUncompressed: Boolean,
  )
}
