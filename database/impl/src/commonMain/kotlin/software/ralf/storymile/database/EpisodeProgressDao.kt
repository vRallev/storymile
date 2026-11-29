package software.ralf.storymile.database

import androidx.room3.Dao
import androidx.room3.Embedded
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.flow.Flow
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.podcast.EpisodeProgress
import software.ralf.storymile.podcast.LocalEpisodeId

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

  @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun save(progress: EpisodeProgressEntity)

  data class QueuedProgress(
    @Embedded val key: EpisodeKey,
    val episodeRowId: Long,
    val positionMillis: Long,
    val isCompleted: Boolean,
  ) {
    fun toProgress(): EpisodeProgress =
      EpisodeProgress(
        episodeId = LocalEpisodeId(episodeRowId),
        position = positionMillis.milliseconds,
        isCompleted = isCompleted,
      )
  }
}
