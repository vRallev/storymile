package software.ralf.storymile.http

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.ktor.client.HttpClient as KtorClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.js.Js
import io.ktor.client.engine.js.JsError

@ContributesBinding(AppScope::class)
class WasmJsKtorClientFactory : KtorClientFactory() {
  override fun create(configure: HttpClientConfig<*>.() -> Unit): KtorClient =
    KtorClient(Js) { configure(this) }

  internal override suspend fun getStream(
    client: Lazy<KtorClient>,
    url: String,
    range: String?,
    ifRange: String?,
    onResponse: suspend (HttpClient.StreamResponse) -> Unit,
  ) {
    getBrowserStream(url = url, range = range, ifRange = ifRange, onResponse = onResponse)
  }

  override fun isTransportFailure(cause: Throwable): Boolean =
    super.isTransportFailure(cause) || cause is JsError || cause.cause is JsError
}
