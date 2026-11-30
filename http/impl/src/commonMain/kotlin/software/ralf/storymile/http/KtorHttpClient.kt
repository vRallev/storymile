package software.ralf.storymile.http

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.SingleIn
import io.ktor.client.HttpClient as KtorClient
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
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
  private val textClient by lazy {
    factory
      .create {
        expectSuccess = false
        followRedirects = false
        install(HttpTimeout) {
          requestTimeoutMillis = 30_000
          connectTimeoutMillis = 10_000
          socketTimeoutMillis = 15_000
        }
      }
      .closeWithScope()
  }
  private val streamClient = lazy {
    factory
      .create {
        expectSuccess = false
        followRedirects = true
        install(HttpTimeout) {
          connectTimeoutMillis = 10_000
          socketTimeoutMillis = 15_000
        }
      }
      .closeWithScope()
  }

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
        return when {
          exception is CancellationException -> throw exception
          exception is HttpRequestTimeoutException ||
            exception is ConnectTimeoutException ||
            exception is SocketTimeoutException -> HttpResponse.Error.Timeout(exception)
          factory.isTransportFailure(exception) -> HttpResponse.Error.Transport(exception)
          else -> throw exception
        }
      }
    currentCoroutineContext().ensureActive()
    return response.decode(decode)
  }

  override suspend fun getStream(
    url: String,
    start: Long?,
    endInclusive: Long?,
    onResponse: suspend (HttpClient.StreamResponse) -> Unit,
  ) {
    check(lifetime.isActive) { "The network client is closed." }
    require(start == null || start >= 0)
    require(endInclusive == null || (start != null && endInclusive >= start))
    val range = start?.let { "bytes=$it-${endInclusive?.toString().orEmpty()}" }
    factory.getStream(client = streamClient, url = url, range = range, onResponse = onResponse)
  }

  private fun KtorClient.closeWithScope(): KtorClient {
    lifetime.invokeOnCompletion {
      coroutineContext.cancel()
      close()
    }
    return this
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
      401 -> HttpResponse.Error.Unauthenticated
      in 400..499 -> HttpResponse.Error.Client(statusCode)
      in 500..599 -> HttpResponse.Error.Server(statusCode)
      else -> HttpResponse.Error.UnexpectedStatus(statusCode)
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
          body = if (response.status.value in 200..299) response.bodyAsText() else null,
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
