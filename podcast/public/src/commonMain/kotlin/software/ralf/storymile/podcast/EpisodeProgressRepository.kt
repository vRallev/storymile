package software.ralf.storymile.podcast

import kotlinx.coroutines.flow.StateFlow

/** Listening progress for the active local profile. */
interface EpisodeProgressRepository {
  /**
   * Latest positions for queued episodes, including checkpoints still being written. Null until the
   * queue's positions have loaded. Unplayed entries start at zero.
   */
  val queuedProgress: StateFlow<Map<EpisodeKey, EpisodeProgress>?>

  /** Saves an updated copy of this [episode]'s progress, including backward seeks, in order. */
  fun saveProgress(episode: EpisodeSnapshot, progress: EpisodeProgress)
}

/** Returns the latest position for [episode] while it is queued. */
fun EpisodeProgressRepository.progress(episode: EpisodeSnapshot): EpisodeProgress? =
  queuedProgress.value?.get(episode.episodeKey)
