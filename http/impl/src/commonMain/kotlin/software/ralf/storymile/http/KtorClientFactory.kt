package software.ralf.storymile.http

import io.ktor.client.HttpClient as KtorClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.cancel
import io.ktor.utils.io.readAvailable
import kotlinx.io.IOException

/** Creates a client that owns its platform engine. */
abstract class KtorClientFactory {
  abstract fun create(configure: HttpClientConfig<*>.() -> Unit): KtorClient

  internal open suspend fun getStream(
    client: Lazy<KtorClient>,
    url: String,
    range: String?,
    onResponse: suspend (HttpClient.StreamResponse) -> Unit,
  ) {
    client.value
      .prepareGet(url) {
        if (range != null) {
          header(HttpHeaders.Range, range)
        }
      }
      .execute { response ->
        val body = response.bodyAsChannel()
        try {
          onResponse(
            object : HttpClient.StreamResponse {
              override val status: Int = response.status.value

              override fun header(name: String): String? = response.headers[name]

              override suspend fun read(maxBytes: Int): ByteArray {
                require(maxBytes > 0)
                val bytes = ByteArray(maxBytes)
                var count: Int
                do {
                  count = body.readAvailable(bytes, offset = 0, length = maxBytes)
                } while (count == 0)
                return if (count < 0) ByteArray(0) else bytes.copyOf(count)
              }
            },
          )
        } finally {
          body.cancel()
        }
      }
  }

  open fun isTransportFailure(cause: Throwable): Boolean = cause is IOException

  open fun isDecompressionFailure(cause: Throwable): Boolean = false
}
