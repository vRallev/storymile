package software.ralf.storymile.downloads

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import software.ralf.storymile.downloads.DownloadRepository.Status
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.user.UserScope

/** Resolves downloads by feed and episode identity, even after the publisher changes the URL. */
@Inject
@SingleIn(UserScope::class)
@ContributesBinding(UserScope::class)
class DownloadedAudioImpl
internal constructor(
  private val repository: DownloadRepository,
  private val files: EpisodeDownloadFiles,
) : DownloadedAudio {
  override suspend fun open(episode: EpisodeKey): DownloadedAudio.File? {
    // Give startup recovery a chance to find a local file before the player starts an HTTP request.
    val state = repository.state.first { !it.isLoading || it.failure != null }
    val request = state.downloads.find { it.episode.episodeKey == episode } ?: return null
    val complete = request.status as? Status.Complete ?: return null
    val size =
      try {
        files.publishedSize(request.id)
      } catch (exception: CancellationException) {
        throw exception
      } catch (_: Exception) {
        return null
      }
    if (size != complete.byteCount) {
      return null
    }

    return object : DownloadedAudio.File {
      override val byteCount = complete.byteCount
      override val contentType =
        complete.contentType?.takeIf { it.startsWith("audio/") }
          ?: request.episode.episode.enclosure.type
          ?: complete.contentType

      override suspend fun read(offset: Long, maxBytes: Int): ByteArray? =
        files.read(downloadId = request.id, offset = offset, maxBytes = maxBytes)
    }
  }
}
