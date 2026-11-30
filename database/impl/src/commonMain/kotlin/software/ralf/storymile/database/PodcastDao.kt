package software.ralf.storymile.database

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.MapColumn
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface PodcastDao {
  @Transaction
  @Query("SELECT * FROM shows WHERE isFollowed ORDER BY feedUrl")
  fun observe(): Flow<List<StoredPodcast>>

  @Query("SELECT feedUrl, playbackSpeedTenths FROM shows WHERE playbackSpeedTenths IS NOT NULL")
  fun observeShowSpeeds():
    Flow<Map<@MapColumn("feedUrl") String, @MapColumn("playbackSpeedTenths") Int>>

  @Query("SELECT id FROM shows WHERE feedUrl = :feedUrl")
  suspend fun findShowId(feedUrl: String): Long?

  @Query("SELECT * FROM shows WHERE feedUrl = :feedUrl")
  suspend fun findShow(feedUrl: String): ShowEntity?

  @Insert suspend fun insertShow(show: ShowEntity): Long

  @Update suspend fun updateShow(show: ShowEntity)

  @Query("UPDATE shows SET isFollowed = 0 WHERE id = :showId") suspend fun clearFollow(showId: Long)

  @Query("UPDATE shows SET playbackSpeedTenths = :speedTenths WHERE id = :showId")
  suspend fun updateSpeed(showId: Long, speedTenths: Int?)

  @Transaction
  suspend fun setShowSpeed(feedUrl: String, speedTenths: Int?) {
    if (speedTenths == null) {
      val showId = findShowId(feedUrl) ?: return
      updateSpeed(showId = showId, speedTenths = null)
      deleteEmptyUnfollowedShow(showId)
    } else {
      // The queue may release its last episode before this selection reaches the database.
      val showId = ensureShow(feedUrl = feedUrl, podcastTitle = "", artworkUrl = null)
      updateSpeed(showId = showId, speedTenths = speedTenths)
    }
  }

  @Query(
    """
    DELETE FROM shows WHERE id = :showId AND NOT isFollowed AND playbackSpeedTenths IS NULL
    AND NOT EXISTS (SELECT 1 FROM episodes WHERE showId = :showId)
    """,
  )
  suspend fun deleteEmptyUnfollowedShow(showId: Long)
}

/** Finds or creates the show within the caller's write transaction. */
internal suspend fun PodcastDao.ensureShow(
  feedUrl: String,
  podcastTitle: String,
  artworkUrl: String?,
): Long {
  val show = findShow(feedUrl)
  if (show == null) {
    return insertShow(
      ShowEntity(
        feedUrl = feedUrl,
        title = podcastTitle,
        description = null,
        author = null,
        artworkUrl = artworkUrl,
        link = null,
      ),
    )
  }
  if (!show.isFollowed) {
    // A show kept only for its playback speed may receive its first metadata here.
    val updated =
      show.copy(
        title = show.title.ifEmpty { podcastTitle },
        artworkUrl = show.artworkUrl ?: artworkUrl,
      )
    if (show != updated) {
      updateShow(updated)
    }
  }
  return show.id
}
