package software.ralf.storymile.podcast.testing

import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.QueueRepository

/** Records drag requests so tests can publish the resulting order separately. */
class FakeQueueRepository(initial: List<EpisodeSnapshot>? = null) :
  FakeEpisodeListRepository(initial), QueueRepository {
  /** Moves in request order, including the exact metadata passed to the repository. */
  val moves: List<Pair<EpisodeSnapshot, EpisodeSnapshot>>
    field = mutableListOf<Pair<EpisodeSnapshot, EpisodeSnapshot>>()

  override fun save(episode: EpisodeSnapshot) = insert(episode, checkNotNull(episodes.value).size)

  override fun addFirst(episode: EpisodeSnapshot) = insert(episode, 0)

  override fun move(episode: EpisodeSnapshot, target: EpisodeSnapshot) {
    moves += episode to target
  }
}
