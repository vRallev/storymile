package software.ralf.storymile.database

import androidx.room3.Dao
import androidx.room3.Embedded
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import software.ralf.storymile.podcast.LocalEpisodeId
import software.ralf.storymile.podcast.PlayedEpisode

@Dao
interface EpisodeHistoryDao {
  @Query(
    """
    SELECT episodes.*, shows.feedUrl, shows.title AS podcastTitle, shows.artworkUrl AS showArtworkUrl,
           played_episodes.lastPlayedAtMillis
    FROM played_episodes
    JOIN episodes ON episodes.id = played_episodes.episodeId
    JOIN shows ON shows.id = episodes.showId
    ORDER BY played_episodes.id DESC
    """,
  )
  fun observe(): Flow<List<Row>>

  /** Replaying replaces the unique episode entry with a new row at the head of history. */
  @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun record(episode: PlayedEpisodeEntity)

  @Query("DELETE FROM played_episodes WHERE episodeId = :episodeId")
  suspend fun delete(episodeId: Long)

  data class Row(@Embedded val stored: StoredEpisode, val lastPlayedAtMillis: Long) {
    fun toPlayedEpisode(): PlayedEpisode =
      PlayedEpisode(
        episodeId = LocalEpisodeId(stored.episode.id),
        lastPlayedAt = Instant.fromEpochMilliseconds(lastPlayedAtMillis),
        feedUrl = stored.feedUrl,
        podcastTitle = stored.podcastTitle,
        artworkUrl = stored.episode.artworkUrl ?: stored.showArtworkUrl,
        episode = stored.episode.toPodcastEpisode(),
      )
  }
}
