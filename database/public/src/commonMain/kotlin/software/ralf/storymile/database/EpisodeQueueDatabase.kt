package software.ralf.storymile.database

import kotlinx.coroutines.flow.Flow
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.QueueRepository.RemovalReason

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

  /**
   * Inserts or moves [episode] after [current] in one transaction. Null selects an empty queue.
   * Ignore a stale selection and keep existing downloads.
   */
  suspend fun enqueueNext(episode: EpisodeSnapshot, current: EpisodeKey?)

  /**
   * Returns the removed position or null if absent. Delete the associated request in the same
   * transaction unless playback finished and the listener chose to keep a manual download.
   */
  suspend fun removeFromQueue(
    key: EpisodeKey,
    reason: RemovalReason = RemovalReason.EXPLICIT,
  ): Long?

  /** Moves [episode] to the index of [target]. Does nothing if either is missing. */
  suspend fun moveInQueue(episode: EpisodeKey, target: EpisodeKey)
}
