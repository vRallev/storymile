package software.ralf.storymile.podcast

import software.ralf.storymile.http.HttpClient

/** Opens a full episode enclosure for offline storage. */
fun interface EpisodeAudioSource {
  /** Runs [onResponse] while the response body for [url] is open. Each call starts at byte zero. */
  suspend fun stream(url: String, onResponse: suspend (HttpClient.StreamResponse) -> Unit)
}
