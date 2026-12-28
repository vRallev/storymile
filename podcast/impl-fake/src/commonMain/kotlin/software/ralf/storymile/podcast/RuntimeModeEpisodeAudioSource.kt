package software.ralf.storymile.podcast

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import software.ralf.storymile.http.HttpClient
import software.ralf.storymile.runtimemode.RuntimeMode
import software.ralf.storymile.runtimemode.RuntimeModeController

/** Only exact catalog URLs in fake mode refer to bundled recordings. */
@ContributesBinding(AppScope::class, replaces = [HttpEpisodeAudioSource::class])
class RuntimeModeEpisodeAudioSource(
  private val controller: RuntimeModeController,
  private val real: HttpEpisodeAudioSource,
) : EpisodeAudioSource {
  override suspend fun stream(
    url: String,
    resume: EpisodeAudioSource.Resume?,
    onResponse: suspend (HttpClient.StreamResponse) -> Unit,
  ) {
    val sample =
      when (controller.mode) {
        RuntimeMode.Real -> null
        RuntimeMode.Fake -> FakePodcasts.audioBytes(url)
      }
    if (sample == null) {
      real.stream(url, resume, onResponse)
    } else {
      onResponse(SampleAudio(sample))
    }
  }

  /** Presents one small bundled MP3 as a bounded stream to the regular download transfer. */
  private class SampleAudio(private val bytes: ByteArray) : HttpClient.StreamResponse {
    private var offset = 0
    override val status = 200

    override fun header(name: String): String? =
      when (name.lowercase()) {
        "content-type" -> "audio/mpeg"
        "content-length" -> bytes.size.toString()
        else -> null
      }

    override suspend fun read(maxBytes: Int): ByteArray {
      val start = offset
      offset += minOf(maxBytes, bytes.size - offset)
      return bytes.copyOfRange(fromIndex = start, toIndex = offset)
    }
  }
}
