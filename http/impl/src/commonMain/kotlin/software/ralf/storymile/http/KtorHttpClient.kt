package software.ralf.storymile.http

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.SingleIn
import io.ktor.client.HttpClient as KtorClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import software.ralf.app.platform.inject.metro.ContributesScoped
import software.ralf.app.platform.scope.Scoped

@SingleIn(AppScope::class)
@ContributesScoped(AppScope::class)
class KtorHttpClient(private val factory: KtorClientFactory) : HttpClient, Scoped {
  private val lifetime = Job()
  private val textClient by lazy { createClient(streaming = false) }
  private val streamClient = lazy { createClient(streaming = true) }

  override fun onExitScope() {
    lifetime.cancel()
  }

  override suspend fun <T : Any> get(
    url: String,
    parameters: Map<String, String>,
    retryUncompressed: Boolean,
    decode: (String) -> T,
  ): HttpResponse<T> {
    check(lifetime.isActive) { "The network client is closed." }
    val response =
      try {
        request(url = url, parameters = parameters, retryUncompressed = retryUncompressed)
      } catch (exception: Throwable) {
        currentCoroutineContext().ensureActive()
        // Ktor reports request, connection and socket timeouts as I/O failures.
        if (exception is CancellationException || !factory.isTransportFailure(exception)) {
          throw exception
        }
        return HttpResponse.Error.Transport(exception)
      }
    currentCoroutineContext().ensureActive()
    return response.decode(decode)
  }

  override suspend fun getStream(
    url: String,
    start: Long?,
    endInclusive: Long?,
    ifRange: String?,
    onResponse: suspend (HttpClient.StreamResponse) -> Unit,
  ) {
    check(lifetime.isActive) { "The network client is closed." }
    require(start == null || start >= 0)
    require(endInclusive == null || (start != null && endInclusive >= start))
    require(ifRange == null || start != null)
    val range = start?.let { "bytes=$it-${endInclusive?.toString().orEmpty()}" }
    factory.getStream(
      client = streamClient,
      url = url,
      range = range,
      ifRange = ifRange,
      onResponse = onResponse,
    )
  }

  /** Streams can run for an entire episode. Only text requests have an overall deadline. */
  private fun createClient(streaming: Boolean): KtorClient {
    val client = factory.create {
      expectSuccess = false
      followRedirects = streaming
      install(HttpTimeout) {
        if (!streaming) {
          requestTimeoutMillis = 30_000
        }
        connectTimeoutMillis = 10_000
        socketTimeoutMillis = 15_000
      }
    }
    lifetime.invokeOnCompletion {
      client.coroutineContext.cancel()
      client.close()
    }
    return client
  }

  private fun <T : Any> Response.decode(decode: (String) -> T): HttpResponse<T> =
    when (statusCode) {
      in 200..299 ->
        try {
          HttpResponse.Success(decode(checkNotNull(body)), statusCode)
        } catch (exception: IllegalArgumentException) {
          HttpResponse.Error.Decoding(cause = exception, afterUncompressedRetry = uncompressed)
        }
      in 300..399 -> HttpResponse.Redirect(statusCode, location)
      else -> HttpResponse.Error.Http(statusCode)
    }

  private suspend fun request(
    url: String,
    parameters: Map<String, String>,
    retryUncompressed: Boolean,
  ): Response =
    try {
      requestOnce(url, parameters)
    } catch (exception: Exception) {
      if (
        !retryUncompressed ||
          exception is CancellationException ||
          !factory.isDecompressionFailure(exception)
      ) {
        throw exception
      }
      currentCoroutineContext().ensureActive()
      requestOnce(url = url, parameters = parameters, uncompressed = true)
    }

  private suspend fun requestOnce(
    url: String,
    parameters: Map<String, String>,
    uncompressed: Boolean = false,
  ): Response =
    textClient
      .prepareGet(url) {
        url { parameters.forEach { (name, value) -> this.parameters.append(name, value) } }
        if (uncompressed) {
          header(HttpHeaders.AcceptEncoding, "identity")
        }
      }
      .execute { response ->
        Response(
          statusCode = response.status.value,
          location = response.headers[HttpHeaders.Location],
          body = ifOrNull(response.status.value in 200..299) { response.bodyAsText() },
          uncompressed = uncompressed,
        )
      }

  private data class Response(
    val statusCode: Int,
    val location: String?,
    val body: String?,
    val uncompressed: Boolean,
  )
}
