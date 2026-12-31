package software.ralf.storymile.database

import kotlinx.coroutines.flow.Flow
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.podcast.EpisodeProgress
import software.ralf.storymile.podcast.EpisodeSnapshot

/** Stores listening progress for the current user's episodes. */
interface EpisodeProgressDatabase {
  /**
   * Progress for every queued episode, keyed by feed URL and source episode ID. Unplayed episodes
   * start at zero.
   */
  val queuedProgress: Flow<Map<EpisodeKey, EpisodeProgress>>

  /** Persisted checkpoints for episode lists, including episodes no longer in the queue. */
  val storedProgress: Flow<Map<EpisodeKey, EpisodeProgress>>

  /**
   * Saves the checkpoint for the row identified by [progress]. If it was pruned, restores
   * [episode].
   */
  suspend fun saveProgress(episode: EpisodeSnapshot, progress: EpisodeProgress)
}
