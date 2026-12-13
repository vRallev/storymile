package software.ralf.storymile.database

import androidx.room3.AutoMigration
import androidx.room3.ConstructedBy
import androidx.room3.Database
import androidx.room3.RoomDatabase
import androidx.room3.withWriteTransaction
import kotlin.time.Instant
import kotlinx.serialization.json.Json
import software.ralf.storymile.podcast.EpisodeProgress
import software.ralf.storymile.podcast.LocalEpisodeId
import software.ralf.storymile.podcast.PodcastEpisode
import software.ralf.storymile.podcast.PodcastFeed
import software.ralf.storymile.podcast.QueuedEpisode
import software.ralf.storymile.podcast.SavedEpisode

@Database(
  entities =
    [
      ShowEntity::class,
      EpisodeEntity::class,
      QueuedEpisodeEntity::class,
      SavedEpisodeEntity::class,
      EpisodeProgressEntity::class,
      PlayedEpisodeEntity::class,
    ],
  version = 2,
  autoMigrations = [AutoMigration(from = 1, to = 2)],
)
@ConstructedBy(RoomPodcastDatabaseConstructor::class)
abstract class RoomPodcastDatabase : RoomDatabase() {
  abstract val podcasts: PodcastDao

  abstract val episodes: EpisodeDao

  abstract val queue: EpisodeQueueDao

  abstract val savedEpisodes: SavedEpisodeDao

  abstract val episodeProgress: EpisodeProgressDao

  abstract val history: EpisodeHistoryDao

  internal suspend fun follow(podcast: PodcastFeed) = withWriteTransaction {
    val shows = podcasts
    val stored = shows.findShow(podcast.feedUrl)
    val show =
      ShowEntity(
        id = stored?.id ?: 0,
        feedUrl = podcast.feedUrl,
        title = podcast.title,
        description = podcast.description,
        author = podcast.author,
        artworkUrl = podcast.artworkUrl,
        link = podcast.link,
        isFollowed = true,
        playbackSpeedTenths = stored?.playbackSpeedTenths,
      )
    val feedEpisodes = podcast.episodes.distinctBy { it.id }
    if (stored == null) {
      // A new show has no retained episode IDs or queue entries to reconcile.
      val showId = shows.insertShow(show)
      episodes.insertEpisodes(
        feedEpisodes.mapIndexed { position, episode ->
          episode.toEntity(showId = showId, feedPosition = position)
        },
      )
    } else {
      if (stored != show) {
        shows.updateShow(show)
      }
      refreshEpisodes(showId = stored.id, feedEpisodes = feedEpisodes)
    }
  }

  internal suspend fun unfollow(feedUrl: String) = withWriteTransaction {
    val shows = podcasts
    val showId = shows.findShowId(feedUrl) ?: return@withWriteTransaction
    shows.clearFollow(showId)
    episodes.clearFeedPositions(showId)
    pruneUnretained(showId)
  }

  internal suspend fun enqueue(queued: QueuedEpisode, position: Long?, atFront: Boolean = false) =
    withWriteTransaction {
      val episodeId =
        ensureEpisode(
          feedUrl = queued.feedUrl,
          podcastTitle = queued.podcastTitle,
          artworkUrl = queued.artworkUrl,
          episode = queued.episode,
        )
      queue.insert(episodeId = episodeId, preferredPosition = position, atFront = atFront)
    }

  internal suspend fun removeFromQueue(feedUrl: String, episodeId: String): Long? =
    withWriteTransaction {
      val showId = podcasts.findShowId(feedUrl) ?: return@withWriteTransaction null
      val position =
        queue.findPosition(feedUrl = feedUrl, sourceEpisodeId = episodeId)
          ?: return@withWriteTransaction null
      queue.delete(showId = showId, sourceEpisodeId = episodeId)
      pruneUnretained(showId)
      position
    }

  internal suspend fun moveInQueue(
    feedUrl: String,
    episodeId: String,
    targetFeedUrl: String,
    targetEpisodeId: String,
  ) = withWriteTransaction {
    val source =
      queue.findPosition(feedUrl = feedUrl, sourceEpisodeId = episodeId)
        ?: return@withWriteTransaction
    val target =
      queue.findPosition(feedUrl = targetFeedUrl, sourceEpisodeId = targetEpisodeId)
        ?: return@withWriteTransaction
    if (source != target) {
      queue.move(sourcePosition = source, targetPosition = target)
    }
  }

  internal suspend fun save(saved: SavedEpisode, previousId: Long?) = withWriteTransaction {
    val episodeId =
      ensureEpisode(
        feedUrl = saved.feedUrl,
        podcastTitle = saved.podcastTitle,
        artworkUrl = saved.artworkUrl,
        episode = saved.episode,
      )
    savedEpisodes.insert(SavedEpisodeEntity(id = previousId ?: 0, episodeId = episodeId))
  }

  internal suspend fun removeSavedEpisode(feedUrl: String, episodeId: String): Long? =
    withWriteTransaction {
      val showId = podcasts.findShowId(feedUrl) ?: return@withWriteTransaction null
      val saved = savedEpisodes
      val id =
        saved.findId(showId = showId, sourceEpisodeId = episodeId)
          ?: return@withWriteTransaction null
      saved.delete(id)
      pruneUnretained(showId)
      id
    }

  internal suspend fun saveProgress(episode: QueuedEpisode, progress: EpisodeProgress) =
    withWriteTransaction {
      episodeProgress.save(
        EpisodeProgressEntity(
          episodeId = playbackEpisodeId(episode = episode, episodeId = progress.episodeId),
          positionMillis = progress.position.inWholeMilliseconds,
          isCompleted = progress.isCompleted,
        ),
      )
    }

  internal suspend fun recordPlayback(
    episode: QueuedEpisode,
    episodeId: LocalEpisodeId,
    lastPlayedAt: Instant,
  ) = withWriteTransaction {
    history.record(
      PlayedEpisodeEntity(
        episodeId = playbackEpisodeId(episode = episode, episodeId = episodeId),
        lastPlayedAtMillis = lastPlayedAt.toEpochMilliseconds(),
      ),
    )
  }

  internal suspend fun removeFromHistory(episodeId: LocalEpisodeId) = withWriteTransaction {
    val showId = episodes.findShowId(episodeId.value) ?: return@withWriteTransaction
    history.delete(episodeId.value)
    pruneUnretained(showId)
  }

  /** Dequeue can prune the row before the first playback write reaches the database. */
  private suspend fun playbackEpisodeId(episode: QueuedEpisode, episodeId: LocalEpisodeId): Long =
    if (episodes.exists(episodeId.value)) {
      episodeId.value
    } else {
      ensureEpisode(
        feedUrl = episode.feedUrl,
        podcastTitle = episode.podcastTitle,
        artworkUrl = episode.artworkUrl,
        episode = episode.episode,
      )
    }

  private suspend fun ensureEpisode(
    feedUrl: String,
    podcastTitle: String,
    artworkUrl: String?,
    episode: PodcastEpisode,
  ): Long {
    val showId =
      podcasts.ensureShow(
        feedUrl = feedUrl,
        podcastTitle = podcastTitle,
        artworkUrl = artworkUrl.takeIf { episode.artworkUrl == null },
      )
    val id =
      episodes.findEpisodeId(showId = showId, sourceEpisodeId = episode.id)
        ?: return episodes.insertEpisode(episode.toEntity(showId = showId, feedPosition = null))
    if (episode.chaptersUrl != null || episode.chapters.isNotEmpty()) {
      episodes.fillMissingChapters(
        id = id,
        mediaUrl = episode.enclosure.url,
        chaptersUrl = episode.chaptersUrl,
        chaptersJson = episode.encodeChapters(),
      )
    }
    return id
  }

  private suspend fun refreshEpisodes(showId: Long, feedEpisodes: List<PodcastEpisode>) {
    val stored = episodes.findEpisodes(showId)
    val storedBySourceId = stored.associateBy { it.sourceEpisodeId }
    val storedByMediaUrl by lazy(LazyThreadSafetyMode.NONE) { stored.groupBy { it.enclosure.url } }
    val incomingSourceIds by
      lazy(LazyThreadSafetyMode.NONE) { feedEpisodes.mapTo(mutableSetOf()) { it.id } }
    val incomingMediaCounts by
      lazy(LazyThreadSafetyMode.NONE) { feedEpisodes.groupingBy { it.enclosure.url }.eachCount() }
    val missing =
      stored.mapNotNullTo(mutableSetOf()) { if (it.feedPosition != null) it.id else null }
    val added = mutableListOf<EpisodeEntity>()
    val updated = mutableListOf<EpisodeEntity>()
    feedEpisodes.forEachIndexed { position, episode ->
      val mediaUrl = episode.enclosure.url
      val match =
        storedBySourceId[episode.id]
          ?: storedByMediaUrl[mediaUrl]?.singleOrNull()?.takeIf {
            it.sourceEpisodeId !in incomingSourceIds && incomingMediaCounts[mediaUrl] == 1
          }
      val row = episode.toEntity(id = match?.id ?: 0, showId = showId, feedPosition = position)
      if (match == null) {
        added += row
      } else {
        missing.remove(match.id)
        if (row != match) {
          updated += row
        }
      }
    }

    if (updated.isNotEmpty()) {
      episodes.updateEpisodes(updated)
    }
    if (added.isNotEmpty()) {
      episodes.insertEpisodes(added)
    }
    if (missing.isNotEmpty()) {
      // Stay within SQLite's bind parameter limit on every platform.
      missing.chunked(999).forEach { episodes.clearFeedPositions(it) }
      episodes.deleteUnretainedEpisodes(showId)
    }
  }

  private suspend fun pruneUnretained(showId: Long) {
    episodes.deleteUnretainedEpisodes(showId)
    podcasts.deleteEmptyUnfollowedShow(showId)
  }

  private fun PodcastEpisode.toEntity(
    id: Long = 0,
    showId: Long,
    feedPosition: Int?,
  ): EpisodeEntity =
    EpisodeEntity(
      id = id,
      showId = showId,
      sourceEpisodeId = this.id,
      feedPosition = feedPosition,
      title = title,
      description = description,
      author = author,
      artworkUrl = artworkUrl,
      publishedAt = publishedAt,
      durationMillis = duration?.inWholeMilliseconds,
      enclosure = enclosure,
      chaptersUrl = chaptersUrl,
      chaptersJson = encodeChapters(),
    )

  private fun PodcastEpisode.encodeChapters(): String? =
    chapters.takeIf { it.isNotEmpty() }?.let { Json.encodeToString(it) }
}
