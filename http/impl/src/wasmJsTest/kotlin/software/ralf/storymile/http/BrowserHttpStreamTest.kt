package software.ralf.storymile.http

import assertk.assertFailure
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotInstanceOf
import kotlin.test.Test
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import software.ralf.app.platform.scope.runTestWithScope

class BrowserHttpStreamTest {
  @Test
  fun `a stalled fetch fails while a shorter caller timeout cancels`() = runTestWithScope { scope ->
    val client: HttpClient = KtorHttpClient(WasmJsKtorClientFactory()).also { scope.register(it) }
    val restore = stallFetch()
    try {
      val url = "https://example.test/episode"
      assertFailure { client.getStream(url = url, start = null) {} }
        .isNotInstanceOf<CancellationException>()
      assertFailure { withTimeout(1_000) { client.getStream(url = url, start = null) {} } }
        .isInstanceOf<TimeoutCancellationException>()
    } finally {
      restore()
    }
  }
}

@JsFun(
  """() => {
    const previous = globalThis.fetch;
    globalThis.fetch = (_, { signal }) => new Promise((resolve, reject) => {
      signal.addEventListener('abort', () => reject(signal.reason), { once: true });
    });
    return () => { globalThis.fetch = previous; };
  }""",
)
private external fun stallFetch(): () -> Unit
