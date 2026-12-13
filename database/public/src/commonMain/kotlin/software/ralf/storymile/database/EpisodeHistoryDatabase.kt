package software.ralf.storymile.database

import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.LocalEpisodeId
import software.ralf.storymile.podcast.PlayedEpisode

/** Stores listening history in the current user's podcast database. */
interface EpisodeHistoryDatabase {
  /** Played episodes with their stored details, most recent playback first. */
  val playedEpisodes: Flow<List<PlayedEpisode>>

  /** Records a playback start for [episodeId], restoring [episode] if its row was pruned. */
  suspend fun recordPlayback(
    episode: EpisodeSnapshot,
    episodeId: LocalEpisodeId,
    lastPlayedAt: Instant,
  )

  /** Deletes the history entry and releases metadata held only by that entry. */
  suspend fun removeFromHistory(episodeId: LocalEpisodeId)
}
