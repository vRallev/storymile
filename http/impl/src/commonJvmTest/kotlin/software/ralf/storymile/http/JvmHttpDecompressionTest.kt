package software.ralf.storymile.http

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import com.sun.net.httpserver.HttpServer
import io.ktor.http.HttpHeaders
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.GZIPOutputStream
import kotlin.test.Test
import software.ralf.app.platform.scope.runTestWithScope

class JvmHttpDecompressionTest {
  @Test
  fun `a corrupt gzip response retries with identity when requested`() = runTestWithScope { scope ->
    val client: HttpClient = KtorHttpClient(JvmKtorClientFactory()).also { scope.register(it) }

    withFeedServer { url, encodings ->
      assertThat(client.get(url = url, retryUncompressed = true) { it })
        .isEqualTo(HttpResponse.Success(data = "episode feed", statusCode = 200))
      assertThat(encodings).containsExactly("gzip", "identity")
    }
  }

  @Test
  fun `decoding failure reports that the body came from the uncompressed retry`() =
    runTestWithScope { scope ->
      val client: HttpClient = KtorHttpClient(JvmKtorClientFactory()).also { scope.register(it) }
      val failure = IllegalArgumentException("Invalid feed")

      withFeedServer { url, encodings ->
        assertThat(client.get(url = url, retryUncompressed = true) { throw failure })
          .isEqualTo(HttpResponse.Error.Decoding(cause = failure, afterUncompressedRetry = true))
        assertThat(encodings).containsExactly("gzip", "identity")
      }
    }

  @Test
  fun `a corrupt gzip response returns a transport failure by default`() =
    runTestWithScope { scope ->
      val client: HttpClient = KtorHttpClient(JvmKtorClientFactory()).also { scope.register(it) }

      withFeedServer { url, encodings ->
        assertThat(client.get(url) { it }).isInstanceOf<HttpResponse.Error.Transport>()
        assertThat(encodings).containsExactly("gzip")
      }
    }

  private suspend fun withFeedServer(block: suspend (String, List<String?>) -> Unit) {
    val feed = "episode feed".encodeToByteArray()
    val gzip =
      ByteArrayOutputStream()
        .also { bytes ->
          GZIPOutputStream(bytes).use { it.write(feed) }
        }
        .toByteArray()
    // The first deflate block starts after the gzip header. Set its reserved block type.
    gzip[10] = 0b111
    val encodings = CopyOnWriteArrayList<String?>()
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/feed") { request ->
      request.use {
        val encoding = it.requestHeaders.getFirst(HttpHeaders.AcceptEncoding)
        encodings += encoding
        val body =
          if (encoding == "identity") {
            feed
          } else {
            it.responseHeaders.add(HttpHeaders.ContentEncoding, "gzip")
            gzip
          }
        it.sendResponseHeaders(200, body.size.toLong())
        it.responseBody.write(body)
      }
    }
    server.start()
    try {
      block("http://127.0.0.1:${server.address.port}/feed", encodings)
    } finally {
      server.stop(0)
    }
  }
}
