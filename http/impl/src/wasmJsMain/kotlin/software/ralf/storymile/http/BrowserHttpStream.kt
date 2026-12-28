package software.ralf.storymile.http

import kotlin.js.JsAny
import kotlin.js.Promise
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.await
import kotlinx.coroutines.withTimeoutOrNull

internal suspend fun getBrowserStream(
  url: String,
  range: String?,
  ifRange: String?,
  onResponse: suspend (HttpClient.StreamResponse) -> Unit,
) {
  val request = browserRequest()
  try {
    val response = request.open(url = url, range = range, ifRange = ifRange).awaitStreamData()
    onResponse(
      object : HttpClient.StreamResponse {
        override val status: Int = response.status

        override fun header(name: String): String? = response.header(name)

        override suspend fun read(maxBytes: Int): ByteArray {
          require(maxBytes > 0)
          val bytes = response.read(maxBytes).awaitStreamData()
          return ByteArray(bytes.length) { byteAt(bytes = bytes, index = it).toByte() }
        }
      },
    )
  } catch (failure: CancellationException) {
    throw failure
  } catch (failure: Throwable) {
    throw IllegalStateException("Could not fetch episode audio.", failure)
  } finally {
    request.abort()
  }
}

/** Report a stalled fetch as an I/O failure while preserving cancellation by the caller. */
private suspend fun <T : JsAny> Promise<T>.awaitStreamData(): T =
  withTimeoutOrNull(15_000) { await() } ?: throw IllegalStateException("Episode audio timed out.")

private external interface BrowserMediaRequest : JsAny {
  fun open(url: String, range: String?, ifRange: String?): Promise<BrowserMediaResponse>

  fun abort()
}

private external interface BrowserMediaResponse : JsAny {
  val status: Int

  fun header(name: String): String?

  fun read(maxBytes: Int): Promise<BrowserMediaBytes>
}

private external interface BrowserMediaBytes : JsAny {
  val length: Int
}

// Ktor removes Content-Length in browsers. Keep it for media ranges and check EOF in the
// reader.
@JsFun(
  """() => {
    const controller = new AbortController();
    return {
      async open(url, range, ifRange) {
        const headers = range === null ? {} : { Range: range };
        if (ifRange !== null) headers["If-Range"] = ifRange;
        const response = await fetch(url, { headers, signal: controller.signal });
        const reader = response.body?.getReader();
        let unread = new Uint8Array(0);
        return {
          status: response.status,
          header(name) {
            const coding = response.headers.get('Content-Encoding');
            if (coding && coding.toLowerCase() !== 'identity' &&
              (name === 'Content-Length' || name === 'Content-Range')) return null;
            return response.headers.get(name);
          },
          async read(size) {
            while (unread.length === 0) {
              if (!reader) return unread;
              const { value, done } = await reader.read();
              if (done) return unread;
              unread = value;
            }
            const bytes = unread.subarray(0, size);
            unread = unread.subarray(bytes.length);
            return bytes;
          }
        };
      },
      abort() { controller.abort(); }
    };
  }""",
)
private external fun browserRequest(): BrowserMediaRequest

@JsFun("(bytes, index) => bytes[index]")
private external fun byteAt(bytes: BrowserMediaBytes, index: Int): Int
