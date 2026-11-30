package software.ralf.storymile.podcast.testing

import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import software.ralf.storymile.podcast.EpisodeHistoryRepository
import software.ralf.storymile.podcast.LocalEpisodeId
import software.ralf.storymile.podcast.PlayedEpisode
import software.ralf.storymile.podcast.QueuedEpisode

/** Stores history in memory. Pass null to start in the loading state. */
class FakeEpisodeHistoryRepository(initial: List<PlayedEpisode>? = emptyList()) :
  EpisodeHistoryRepository {
  override val episodes: StateFlow<List<PlayedEpisode>?>
    field = MutableStateFlow(initial)

  private var playbackCount = 0L

  /** Publishes a history snapshot, most recently played first. */
  fun load(episodes: List<PlayedEpisode>) {
    this.episodes.value = episodes
  }

  override fun record(episode: QueuedEpisode, episodeId: LocalEpisodeId) {
    val entry =
      PlayedEpisode(
        episodeId = episodeId,
        lastPlayedAt = Instant.fromEpochMilliseconds(++playbackCount),
        feedUrl = episode.feedUrl,
        podcastTitle = episode.podcastTitle,
        artworkUrl = episode.artworkUrl,
        episode = episode.episode,
      )
    episodes.value =
      listOf(entry) + episodes.value.orEmpty().filterNot { it.episodeId == episodeId }
  }

  override fun remove(episodeId: LocalEpisodeId) {
    episodes.value = episodes.value?.filterNot { it.episodeId == episodeId }
  }
}
