package software.ralf.storymile.downloads.testing

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import software.ralf.storymile.downloads.DownloadRepository
import software.ralf.storymile.downloads.DownloadRepository.Download
import software.ralf.storymile.downloads.DownloadRepository.State
import software.ralf.storymile.downloads.DownloadRepository.Status
import software.ralf.storymile.downloads.DownloadedAudio
import software.ralf.storymile.downloads.delete
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.podcast.EpisodeSnapshot

/** A download list with explicit progress control and no file or network access. */
open class FakeDownloadRepository(initial: State = State(isLoading = false)) : DownloadRepository {
  final override val state: StateFlow<State>
    field = MutableStateFlow(initial)

  private var nextId = 1L

  /** Publishes a transfer result, progress update or restored profile. */
  fun setState(state: State) {
    this.state.value = state
  }

  override suspend fun openAudio(episode: EpisodeKey): DownloadedAudio? = null

  override fun download(episode: EpisodeSnapshot) {
    val current = state.value
    val existing = current.downloads.find { it.episode.episodeKey == episode.episodeKey }
    if (existing != null) {
      setState(
        current.copy(
          downloads =
            current.downloads.map {
              if (it.id == existing.id) it.copy(automatic = false) else it
            },
        ),
      )
      return
    }
    nextId = maxOf(nextId, (current.downloads.maxOfOrNull { it.id } ?: 0L) + 1)
    val request =
      Download(id = nextId++, episode = episode, automatic = false, status = Status.Pending)
    setState(current.copy(downloads = listOf(request) + current.downloads))
  }

  override fun clearQueueDownloadExclusions() = Unit

  override fun retry(downloadId: Long) {
    val current = state.value
    setState(
      current.copy(
        downloads =
          current.downloads.map {
            val status = it.status
            val canRetry =
              status is Status.Failed || (status is Status.Retrying && status.canRetryNow)
            if (it.id == downloadId && canRetry) {
              it.copy(status = Status.Pending)
            } else {
              it
            }
          },
      ),
    )
  }

  override fun cancel(downloadId: Long) {
    if (state.value.downloads.any { it.id == downloadId && it.status !is Status.Complete }) {
      delete(downloadId)
    }
  }

  override fun delete(downloadIds: Collection<Long>) {
    val ids = downloadIds.toSet()
    val current = state.value
    setState(current.copy(downloads = current.downloads.filterNot { it.id in ids }))
  }
}
