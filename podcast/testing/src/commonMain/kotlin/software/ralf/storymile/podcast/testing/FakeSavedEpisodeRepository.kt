package software.ralf.storymile.podcast.testing

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.SavedEpisodeRepository

/** Keeps saved episodes in memory for tests. Start with null to exercise the loading state. */
class FakeSavedEpisodeRepository(initial: List<EpisodeSnapshot>? = null) : SavedEpisodeRepository {
  override val episodes: StateFlow<List<EpisodeSnapshot>?>
    field = MutableStateFlow(initial)

  fun load(episodes: List<EpisodeSnapshot>) {
    this.episodes.value = episodes
  }

  override fun save(episode: EpisodeSnapshot) {
    val entries = checkNotNull(episodes.value)
    if (entries.none { it.episodeKey == episode.episodeKey }) {
      episodes.value = listOf(episode) + entries
    }
  }

  override fun remove(episode: EpisodeSnapshot) {
    episodes.value = checkNotNull(episodes.value).filterNot { it.episodeKey == episode.episodeKey }
  }

  override fun removeWithUndo(episode: EpisodeSnapshot, onRemoved: (undo: () -> Unit) -> Unit) =
    error("Unexpected saved episode removal with undo")
}
