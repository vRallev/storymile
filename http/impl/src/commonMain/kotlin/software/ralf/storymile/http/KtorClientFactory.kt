package software.ralf.storymile.http

import io.ktor.client.HttpClient as KtorClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.availableForRead
import io.ktor.utils.io.cancel
import io.ktor.utils.io.readFully
import kotlinx.io.IOException

/** Creates a client that owns its platform engine. */
abstract class KtorClientFactory {
  abstract fun create(configure: HttpClientConfig<*>.() -> Unit): KtorClient

  internal open suspend fun getStream(
    client: Lazy<KtorClient>,
    url: String,
    range: String?,
    ifRange: String?,
    onResponse: suspend (HttpClient.StreamResponse) -> Unit,
  ) {
    client.value
      .prepareGet(url) {
        // Byte offsets must refer to the same encoding on initial and resumed requests.
        header(HttpHeaders.AcceptEncoding, "identity")
        if (range != null) {
          header(HttpHeaders.Range, range)
          if (ifRange != null) {
            header(HttpHeaders.IfRange, ifRange)
          }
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
                if (!body.awaitContent()) {
                  return ByteArray(0)
                }
                // Read only buffered bytes so a short packet can reach playback immediately.
                val bytes = ByteArray(minOf(maxBytes, body.availableForRead))
                body.readFully(bytes)
                return bytes
              }

              override suspend fun readInto(destination: ByteArray, offset: Int): Int {
                require(offset in destination.indices)
                if (!body.awaitContent()) {
                  return 0
                }
                // Consume buffered bytes directly into the download block, even for short packets.
                val count = minOf(destination.size - offset, body.availableForRead)
                body.readFully(out = destination, start = offset, end = offset + count)
                return count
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
