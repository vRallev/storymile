package software.ralf.storymile.podcast

import kotlinx.coroutines.flow.StateFlow

/** Listening progress for the active local profile. */
interface EpisodeProgressRepository {
  /**
   * Stored positions for queued episodes, keyed by feed URL and source episode ID. Null until the
   * queue's positions have loaded. Unplayed entries start at zero.
   */
  val queuedProgress: StateFlow<Map<Pair<String, String>, EpisodeProgress>?>

  /** Returns the latest position, including a checkpoint that is still being written. */
  fun progress(episode: QueuedEpisode): EpisodeProgress?

  /** Saves an updated copy of this [episode]'s progress, including backward seeks, in order. */
  fun saveProgress(episode: QueuedEpisode, progress: EpisodeProgress)
}
