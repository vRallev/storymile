package software.ralf.storymile.database

import androidx.room3.Dao
import androidx.room3.Embedded
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.Update
import kotlinx.coroutines.flow.Flow
import software.ralf.storymile.podcast.LocalEpisodeId

@Dao
interface EpisodeDownloadDao {
  @Query(
    """
    SELECT episodes.*, shows.feedUrl, shows.title AS podcastTitle, shows.artworkUrl AS showArtworkUrl,
           episode_downloads.id AS downloadId, sourceUrl, origin, byteCount, contentType,
           failure, retryCount, nextRetryAt
    FROM episode_downloads
    JOIN episodes ON episodes.id = episode_downloads.episodeId
    JOIN shows ON shows.id = episodes.showId
    ORDER BY episode_downloads.id DESC
    """,
  )
  fun observe(): Flow<List<Row>>

  // Use the same snapshot for membership and insertion. A stale observer cannot resurrect a row.
  @Query(
    """
    INSERT INTO episode_downloads (episodeId, sourceUrl, origin)
    SELECT q.episodeId, episodes.url, :origin FROM queued_episodes q
    JOIN episodes ON episodes.id = q.episodeId
    WHERE q.downloadExcluded = 0
    AND NOT EXISTS (SELECT 1 FROM episode_downloads d WHERE d.episodeId = q.episodeId)
    ORDER BY q.position, q.id
    """,
  )
  suspend fun requestQueued(origin: EpisodeDownload.Origin)

  @Query(
    """
    DELETE FROM episode_downloads WHERE origin = :origin AND byteCount IS NULL
    AND episodeId IN (SELECT episodeId FROM queued_episodes)
    """,
  )
  suspend fun cancelPendingQueued(origin: EpisodeDownload.Origin)

  @Query("SELECT * FROM episode_downloads WHERE episodeId = :episodeId")
  suspend fun find(episodeId: Long): EpisodeDownloadEntity?

  @Insert suspend fun insert(download: EpisodeDownloadEntity): Long

  @Update suspend fun update(download: EpisodeDownloadEntity)

  @Query(
    """
    UPDATE episode_downloads SET byteCount = :byteCount, contentType = :contentType,
      failure = NULL, retryCount = 0, nextRetryAt = NULL
    WHERE id = :downloadId AND byteCount IS NULL
    """,
  )
  suspend fun complete(downloadId: Long, byteCount: Long, contentType: String?)

  @Query(
    """
    SELECT episodes.showId FROM episode_downloads
    JOIN episodes ON episodes.id = episode_downloads.episodeId
    WHERE episode_downloads.id = :downloadId
    """,
  )
  suspend fun findShowId(downloadId: Long): Long?

  @Query(
    """
    UPDATE episode_downloads SET failure = :failure, retryCount = :retryCount,
      nextRetryAt = :nextRetryAt
    WHERE id = :downloadId AND byteCount IS NULL
    """,
  )
  suspend fun updateRetry(
    downloadId: Long,
    failure: EpisodeDownload.Failure?,
    retryCount: Int,
    nextRetryAt: Long?,
  )

  @Query(
    """
    UPDATE episode_downloads SET byteCount = NULL, contentType = NULL, failure = NULL,
      retryCount = 0, nextRetryAt = NULL
    WHERE id = :downloadId
    """,
  )
  suspend fun reset(downloadId: Long)

  @Query("DELETE FROM episode_downloads WHERE id = :downloadId")
  suspend fun delete(downloadId: Long)

  data class Row(
    @Embedded val stored: StoredEpisode,
    val downloadId: Long,
    val sourceUrl: String,
    val origin: EpisodeDownload.Origin,
    val byteCount: Long?,
    val contentType: String?,
    val failure: EpisodeDownload.Failure?,
    val retryCount: Int,
    val nextRetryAt: Long?,
  ) {
    fun toDownload(): EpisodeDownload =
      EpisodeDownload(
        downloadId = downloadId,
        episodeId = LocalEpisodeId(stored.episode.id),
        snapshot = stored.toSnapshot(),
        sourceUrl = sourceUrl,
        origin = origin,
        byteCount = byteCount,
        contentType = contentType,
        failure = failure,
        retryCount = retryCount,
        nextRetryAt = nextRetryAt,
      )
  }
}
