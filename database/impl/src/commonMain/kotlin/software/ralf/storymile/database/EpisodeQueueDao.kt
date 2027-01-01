package software.ralf.storymile.database

import androidx.room3.Dao
import androidx.room3.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface EpisodeQueueDao {
  @Query(
    """
    SELECT episodes.*, shows.feedUrl, shows.title AS podcastTitle, shows.artworkUrl AS showArtworkUrl
    FROM queued_episodes
    JOIN episodes ON episodes.id = queued_episodes.episodeId
    JOIN shows ON shows.id = episodes.showId
    ORDER BY queued_episodes.position, queued_episodes.id
    """,
  )
  fun observe(): Flow<List<StoredEpisode>>

  @Query(
    """
    INSERT OR IGNORE INTO queued_episodes (episodeId, position)
    VALUES (
      :episodeId,
      CASE
        WHEN :atFront THEN (SELECT COALESCE(MIN(position) - 1, 1) FROM queued_episodes)
        WHEN :preferredPosition IS NOT NULL AND NOT EXISTS (
          SELECT 1 FROM queued_episodes WHERE position = :preferredPosition
        ) THEN :preferredPosition
        ELSE (SELECT COALESCE(MAX(position), 0) + 1 FROM queued_episodes)
      END
    )
    """,
  )
  suspend fun insert(episodeId: Long, preferredPosition: Long?, atFront: Boolean)

  @Query(
    """
    DELETE FROM queued_episodes
    WHERE episodeId IN (SELECT id FROM episodes WHERE showId = :showId AND sourceEpisodeId = :sourceEpisodeId)
    """,
  )
  suspend fun delete(showId: Long, sourceEpisodeId: String)

  @Query(
    """
    SELECT queued_episodes.position
    FROM queued_episodes
    JOIN episodes ON episodes.id = queued_episodes.episodeId
    JOIN shows ON shows.id = episodes.showId
    WHERE shows.feedUrl = :feedUrl AND episodes.sourceEpisodeId = :sourceEpisodeId
    """,
  )
  suspend fun findPosition(feedUrl: String, sourceEpisodeId: String): Long?

  /** A removal can leave a gap. Null requests the first remaining position. */
  @Query("SELECT MIN(position) FROM queued_episodes WHERE :after IS NULL OR position > :after")
  suspend fun nextPosition(after: Long?): Long?

  @Query(
    """
    UPDATE queued_episodes
    SET position = CASE
      WHEN position = :sourcePosition THEN :targetPosition
      WHEN :sourcePosition < :targetPosition THEN position - 1
      ELSE position + 1
    END
    WHERE position BETWEEN min(:sourcePosition, :targetPosition) AND max(:sourcePosition, :targetPosition)
    """,
  )
  suspend fun move(sourcePosition: Long, targetPosition: Long)

  @Query(
    """
    SELECT EXISTS (
      SELECT 1 FROM queued_episodes q WHERE q.downloadExcluded = 0
      AND NOT EXISTS (SELECT 1 FROM episode_downloads d WHERE d.episodeId = q.episodeId)
    )
    """,
  )
  fun observeQueueNeedsDownloads(): Flow<Boolean>

  @Query(
    """
    UPDATE queued_episodes SET downloadExcluded = 1
    WHERE episodeId = (SELECT episodeId FROM episode_downloads WHERE id = :downloadId)
    """,
  )
  suspend fun excludeFromQueueDownloads(downloadId: Long)

  @Query(
    "UPDATE queued_episodes SET downloadExcluded = 0 WHERE episodeId = :episodeId AND downloadExcluded = 1",
  )
  suspend fun allowQueueDownload(episodeId: Long)

  @Query("UPDATE queued_episodes SET downloadExcluded = 0 WHERE downloadExcluded = 1")
  suspend fun clearQueueDownloadExclusions()
}
