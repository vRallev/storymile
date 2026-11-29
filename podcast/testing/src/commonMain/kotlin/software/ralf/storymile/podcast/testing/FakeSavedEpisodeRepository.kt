package software.ralf.storymile.podcast.testing

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import software.ralf.storymile.podcast.SavedEpisode
import software.ralf.storymile.podcast.SavedEpisodeRepository

/** Keeps saved episodes in memory for tests. Start with null to exercise the loading state. */
class FakeSavedEpisodeRepository(initial: List<SavedEpisode>? = null) : SavedEpisodeRepository {
  override val episodes: StateFlow<List<SavedEpisode>?>
    field = MutableStateFlow(initial)

  fun load(episodes: List<SavedEpisode>) {
    this.episodes.value = episodes
  }

  override fun save(episode: SavedEpisode) {
    val entries = checkNotNull(episodes.value)
    if (entries.none { it.matches(episode) }) {
      episodes.value = listOf(episode) + entries
    }
  }

  override fun remove(episode: SavedEpisode) {
    episodes.value = checkNotNull(episodes.value).filterNot { it.matches(episode) }
  }

  override fun removeWithUndo(episode: SavedEpisode, onRemoved: (undo: () -> Unit) -> Unit) =
    error("Unexpected saved episode removal with undo")

  private fun SavedEpisode.matches(other: SavedEpisode): Boolean =
    feedUrl == other.feedUrl && episode.id == other.episode.id
}
