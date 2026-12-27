package software.ralf.storymile.downloads

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import software.ralf.storymile.downloads.DownloadRepository.State
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.user.UserScope

/** Browsers have no advance download store. Keep requests inert even outside the UI. */
@SingleIn(UserScope::class)
@ContributesBinding(UserScope::class)
class UnavailableDownloadRepository : DownloadRepository {
  override val state: StateFlow<State> = MutableStateFlow(State(isLoading = false))

  override suspend fun openAudio(episode: EpisodeKey): DownloadedAudio? = null

  override fun download(episode: EpisodeSnapshot) = Unit

  override fun clearQueueDownloadExclusions() = Unit

  override fun retry(downloadId: Long) = Unit

  override fun cancel(downloadId: Long) = Unit

  override fun delete(downloadIds: Collection<Long>) = Unit
}
