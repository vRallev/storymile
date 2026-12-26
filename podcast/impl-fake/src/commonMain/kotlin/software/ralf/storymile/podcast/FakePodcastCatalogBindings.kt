package software.ralf.storymile.podcast

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Named
import dev.zacsweers.metro.Provides
import software.ralf.storymile.http.HttpClient
import software.ralf.storymile.runtimemode.RuntimeMode
import software.ralf.storymile.runtimemode.RuntimeModeController

@ContributesTo(AppScope::class)
@BindingContainer
interface FakePodcastCatalogBindings {
  companion object {
    @Provides @Named("fakePodcastFeeds") fun feeds(): Map<String, PodcastFeed> = FakePodcasts.feeds

    @Provides
    @Named("fakePodcastEpisodeIds")
    fun episodeIds(): List<String> = FakePodcasts.queue.map { it.episode.id }

    @Provides
    @Named("fakePodcastAudioUri")
    fun audioUri(): (String) -> String? = { FakePodcasts.audioUri(it) }

    /** Supply a fresh response for each sample download. All other requests use HTTP. */
    @Provides
    @Named("fakePodcastAudioStream")
    fun audioStream(
      controller: RuntimeModeController,
    ): suspend (String) -> HttpClient.StreamResponse? = { url ->
      when (controller.mode) {
        RuntimeMode.Real -> null
        RuntimeMode.Fake -> FakePodcasts.audioBytes(url)?.let { SampleAudio(it) }
      }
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
