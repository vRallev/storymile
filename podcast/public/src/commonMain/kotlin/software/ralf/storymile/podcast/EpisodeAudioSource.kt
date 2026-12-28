package software.ralf.storymile.podcast

import software.ralf.storymile.http.HttpClient

/** Opens an episode enclosure for offline storage. */
interface EpisodeAudioSource {
  /** Read the response while it is open. Even with [resume], the server may send the full file. */
  suspend fun stream(
    url: String,
    resume: Resume? = null,
    onResponse: suspend (HttpClient.StreamResponse) -> Unit,
  )

  /** Request the remaining bytes only for the same recording. */
  data class Resume(
    /** First byte missing from the local file. */
    val offset: Long,
    /** Strong ETag from the original response, including its quotes. */
    val etag: String,
  )
}
