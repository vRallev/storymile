package software.ralf.storymile.http

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.ktor.client.HttpClient as KtorClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.okhttp.OkHttp
import java.util.zip.DataFormatException
import java.util.zip.ZipException

@ContributesBinding(AppScope::class)
class JvmKtorClientFactory : KtorClientFactory() {
  override fun create(configure: HttpClientConfig<*>.() -> Unit): KtorClient =
    KtorClient(OkHttp) {
      configure(this)
      engine {
        config {
          followRedirects(false)
          followSslRedirects(false)
        }
      }
    }

  override fun isDecompressionFailure(cause: Throwable): Boolean =
    generateSequence(cause) { it.cause }.any { it is DataFormatException || it is ZipException }
}
