package software.ralf.storymile.podcast

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import software.ralf.storymile.http.HttpClient

/** Binds each requested range to the recording that supplied the saved bytes. */
@Inject
@ContributesBinding(AppScope::class)
class HttpEpisodeAudioSource(private val client: HttpClient) : EpisodeAudioSource {
  override suspend fun stream(
    url: String,
    resume: EpisodeAudioSource.Resume?,
    onResponse: suspend (HttpClient.StreamResponse) -> Unit,
  ) {
    client.getStream(
      url = url,
      start = resume?.offset,
      ifRange = resume?.etag,
      onResponse = onResponse,
    )
  }
}
