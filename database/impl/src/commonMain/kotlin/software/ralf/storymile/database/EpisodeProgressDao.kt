package software.ralf.storymile.database

import androidx.room3.Dao
import androidx.room3.Embedded
import androidx.room3.Query
import androidx.room3.Upsert
import kotlinx.coroutines.flow.Flow
import software.ralf.storymile.podcast.EpisodeProgress

@Dao
interface EpisodeProgressDao {
  @Query(
    """
    SELECT shows.feedUrl, episodes.sourceEpisodeId, episodes.id AS episodeRowId,
           COALESCE(episode_progress.positionMillis, 0) AS positionMillis,
           COALESCE(episode_progress.isCompleted, 0) AS isCompleted
    FROM queued_episodes
    LEFT JOIN episode_progress ON episode_progress.episodeId = queued_episodes.episodeId
    JOIN episodes ON episodes.id = queued_episodes.episodeId
    JOIN shows ON shows.id = episodes.showId
    """,
  )
  fun observeQueued(): Flow<List<QueuedProgress>>

  @Upsert suspend fun save(progress: EpisodeProgressEntity)

  data class QueuedProgress(
    val feedUrl: String,
    val sourceEpisodeId: String,
    @Embedded val progress: EpisodeProgress,
  )
}
