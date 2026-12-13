package software.ralf.storymile.database

import kotlinx.coroutines.flow.Flow
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.podcast.EpisodeSnapshot

/** Stores the queue in the current user's podcast database. */
interface EpisodeQueueDatabase {
  /** Episodes in queue order with their saved metadata. Emits an empty list when empty. */
  val queuedEpisodes: Flow<List<EpisodeSnapshot>>

  /**
   * Enqueues an episode if it is absent. When [atFront] is true, inserts before the first entry.
   * Otherwise uses [preferredPosition] if free, or appends.
   */
  suspend fun enqueue(
    episode: EpisodeSnapshot,
    preferredPosition: Long? = null,
    atFront: Boolean = false,
  )

  /** Removes the episode and returns its sort position, or null if the episode was absent. */
  suspend fun removeFromQueue(key: EpisodeKey): Long?

  /** Moves [episode] to the index of [target]. Does nothing if either is missing. */
  suspend fun moveInQueue(episode: EpisodeKey, target: EpisodeKey)
}
