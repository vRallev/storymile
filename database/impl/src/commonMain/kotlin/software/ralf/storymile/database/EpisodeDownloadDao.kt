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
           episode_downloads.id AS downloadId, sourceUrl, origin, byteCount, contentType
    FROM episode_downloads
    JOIN episodes ON episodes.id = episode_downloads.episodeId
    JOIN shows ON shows.id = episodes.showId
    ORDER BY episode_downloads.id DESC
    """,
  )
  fun observe(): Flow<List<Row>>

  @Query("SELECT * FROM episode_downloads WHERE episodeId = :episodeId")
  suspend fun find(episodeId: Long): EpisodeDownloadEntity?

  @Insert suspend fun insert(download: EpisodeDownloadEntity): Long

  @Update suspend fun update(download: EpisodeDownloadEntity)

  @Query(
    """
    UPDATE episode_downloads SET byteCount = :byteCount, contentType = :contentType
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

  @Query("UPDATE episode_downloads SET byteCount = NULL, contentType = NULL WHERE id = :downloadId")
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
      )
  }
}
