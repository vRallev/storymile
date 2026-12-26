package software.ralf.storymile.podcast

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import software.ralf.storymile.http.HttpClient

/** Requests the complete enclosure so a retry cannot mix bytes from different recordings. */
@Inject
@ContributesBinding(AppScope::class)
class HttpEpisodeAudioSource(private val client: HttpClient) : EpisodeAudioSource {
  override suspend fun stream(
    url: String,
    onResponse: suspend (HttpClient.StreamResponse) -> Unit,
  ) {
    client.getStream(url = url, start = null, onResponse = onResponse)
  }
}
