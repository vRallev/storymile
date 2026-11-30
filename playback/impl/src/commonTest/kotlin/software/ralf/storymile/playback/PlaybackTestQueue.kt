package software.ralf.storymile.playback

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import software.ralf.storymile.podcast.QueueRepository
import software.ralf.storymile.podcast.QueuedEpisode

/** Records moves requested by playback. The player supplies the ordered queue. */
internal class PlaybackTestQueue : QueueRepository {
  override val episodes: StateFlow<List<QueuedEpisode>?> = MutableStateFlow(null)

  val moves: List<Pair<QueuedEpisode, QueuedEpisode>>
    field = mutableListOf<Pair<QueuedEpisode, QueuedEpisode>>()

  override fun move(episode: QueuedEpisode, target: QueuedEpisode) {
    moves += episode to target
  }

  override fun save(episode: QueuedEpisode, atFront: Boolean, onComplete: (Boolean) -> Unit) =
    error("Unexpected queue insertion")

  override fun remove(episode: QueuedEpisode) = error("Unexpected queue removal")

  override fun removeWithUndo(episode: QueuedEpisode, onRemoved: (undo: () -> Unit) -> Unit) =
    error("Unexpected queue removal")
}
