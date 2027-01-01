package software.ralf.storymile.playback

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.QueueRepository

/** Records moves requested by playback. The player supplies the ordered queue. */
internal class PlaybackTestQueue : QueueRepository {
  override val episodes: StateFlow<List<EpisodeSnapshot>?> = MutableStateFlow(null)

  val moves: List<Pair<EpisodeSnapshot, EpisodeSnapshot>>
    field = mutableListOf<Pair<EpisodeSnapshot, EpisodeSnapshot>>()

  override fun move(episode: EpisodeSnapshot, target: EpisodeSnapshot) {
    moves += episode to target
  }

  override fun save(episode: EpisodeSnapshot, atFront: Boolean) =
    error("Unexpected queue insertion")

  override fun playNext(episode: EpisodeSnapshot, current: EpisodeSnapshot?) =
    error("Unexpected Play next")

  override fun remove(episode: EpisodeSnapshot, reason: QueueRepository.RemovalReason) =
    error("Unexpected queue removal")

  override fun removeWithUndo(episode: EpisodeSnapshot, onRemoved: (undo: () -> Unit) -> Unit) =
    error("Unexpected queue removal")
}
