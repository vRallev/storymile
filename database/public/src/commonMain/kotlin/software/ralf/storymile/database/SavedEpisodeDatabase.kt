package software.ralf.storymile.database

import kotlinx.coroutines.flow.Flow
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.podcast.EpisodeSnapshot

/** Stores saved episodes in the current user's podcast database. */
interface SavedEpisodeDatabase {
  /** Saved episodes with their metadata, most recently saved first. */
  val savedEpisodes: Flow<List<EpisodeSnapshot>>

  /** Saves [episode] if absent. Pass its [previousId] from removal to restore its order. */
  suspend fun save(episode: EpisodeSnapshot, previousId: Long? = null)

  /** Removes the saved entry and returns its ID, or null if absent. */
  suspend fun removeSavedEpisode(key: EpisodeKey): Long?
}
