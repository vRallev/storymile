package software.ralf.storymile.podcast.testing

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import software.ralf.storymile.podcast.EpisodeListRepository
import software.ralf.storymile.podcast.EpisodeSnapshot

/** Publishes list changes synchronously for presenter tests. Null represents a pending read. */
sealed class FakeEpisodeListRepository(initial: List<EpisodeSnapshot>?) : EpisodeListRepository {
  final override val episodes: StateFlow<List<EpisodeSnapshot>?>
    field = MutableStateFlow(initial)

  /** Simulates a repository update or reload. */
  fun load(episodes: List<EpisodeSnapshot>?) {
    this.episodes.value = episodes
  }

  override fun remove(episode: EpisodeSnapshot, onRemoved: (undo: () -> Unit) -> Unit) {
    val entries = checkNotNull(episodes.value)
    val index = entries.indexOfFirst { it.episodeKey == episode.episodeKey }
    if (index < 0) {
      return
    }
    load(entries.toMutableList().apply { removeAt(index) })
    onRemoved { insert(entries[index], index) }
  }

  /** Keep the existing position when the same episode is added twice. */
  protected fun insert(episode: EpisodeSnapshot, index: Int) {
    val entries = checkNotNull(episodes.value)
    if (entries.none { it.episodeKey == episode.episodeKey }) {
      load(entries.toMutableList().apply { add(index.coerceAtMost(size), episode) })
    }
  }
}
