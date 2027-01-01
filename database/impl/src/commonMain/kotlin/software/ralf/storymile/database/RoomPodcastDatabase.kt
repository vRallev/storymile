package software.ralf.storymile.database

import androidx.room3.ConstructedBy
import androidx.room3.Database
import androidx.room3.RoomDatabase
import androidx.room3.withWriteTransaction
import kotlin.time.Instant
import kotlinx.serialization.json.Json
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.podcast.EpisodeProgress
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.LocalEpisodeId
import software.ralf.storymile.podcast.PodcastEpisode
import software.ralf.storymile.podcast.PodcastFeed
import software.ralf.storymile.podcast.QueueRepository.RemovalReason

@Database(
  entities =
    [
      ShowEntity::class,
      EpisodeEntity::class,
      QueuedEpisodeEntity::class,
      SavedEpisodeEntity::class,
      EpisodeProgressEntity::class,
      PlayedEpisodeEntity::class,
      EpisodeDownloadEntity::class,
    ],
  version = 1,
)
@ConstructedBy(RoomPodcastDatabaseConstructor::class)
abstract class RoomPodcastDatabase : RoomDatabase() {
  abstract val podcasts: PodcastDao

  abstract val episodes: EpisodeDao

  abstract val queue: EpisodeQueueDao

  abstract val savedEpisodes: SavedEpisodeDao

  abstract val episodeProgress: EpisodeProgressDao

  abstract val history: EpisodeHistoryDao

  abstract val downloads: EpisodeDownloadDao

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

  internal suspend fun enqueue(queued: EpisodeSnapshot, position: Long?, atFront: Boolean = false) =
    withWriteTransaction {
      val episodeId = ensureEpisode(queued)
      queue.insert(episodeId = episodeId, preferredPosition = position, atFront = atFront)
    }

  /** Keep the existing queue row and its download settings when the episode moves. */
  internal suspend fun enqueueNext(episode: EpisodeSnapshot, current: EpisodeKey?) =
    withWriteTransaction {
      if (episode.episodeKey == current) {
        return@withWriteTransaction
      }
      val anchor = current?.let { queuePosition(it) ?: return@withWriteTransaction }
      val next = queue.nextPosition(anchor)
      if (anchor == null && next != null) {
        // The player had no selection, but the queue is no longer empty.
        return@withWriteTransaction
      }
      val from =
        queuePosition(episode.episodeKey)
          ?: run {
            queue.insert(
              episodeId = ensureEpisode(episode),
              preferredPosition = null,
              atFront = false,
            )
            checkNotNull(queuePosition(episode.episodeKey))
          }
      // A delayed tap can reach the writer after the player wraps its next row to the front.
      if (next == null && from == queue.nextPosition(null)) {
        return@withWriteTransaction
      }
      // Moving from before the current row shifts that row back one position.
      val to = if (anchor != null && from < anchor) anchor else next ?: return@withWriteTransaction
      if (from != to) {
        queue.move(sourcePosition = from, targetPosition = to)
      }
    }

  internal suspend fun removeFromQueue(
    key: EpisodeKey,
    reason: RemovalReason = RemovalReason.EXPLICIT,
  ): Long? = withWriteTransaction {
    val showId = podcasts.findShowId(key.feedUrl) ?: return@withWriteTransaction null
    val position = queuePosition(key) ?: return@withWriteTransaction null
    // Decide against the current request, including any manual promotion, before pruning metadata.
    val episodeId = episodes.findEpisodeId(showId = showId, sourceEpisodeId = key.sourceEpisodeId)
    val download = episodeId?.let { downloads.find(it) }
    if (
      download != null &&
        (reason == RemovalReason.EXPLICIT || download.origin == EpisodeDownload.Origin.AUTOMATIC)
    ) {
      downloads.delete(download.id)
    }
    queue.delete(showId = showId, sourceEpisodeId = key.sourceEpisodeId)
    pruneUnretained(showId)
    position
  }

  internal suspend fun save(saved: EpisodeSnapshot, previousId: Long?) = withWriteTransaction {
    val episodeId = ensureEpisode(saved)
    savedEpisodes.insert(SavedEpisodeEntity(id = previousId ?: 0, episodeId = episodeId))
  }

  internal suspend fun removeSavedEpisode(key: EpisodeKey): Long? = withWriteTransaction {
    val showId = podcasts.findShowId(key.feedUrl) ?: return@withWriteTransaction null
    val saved = savedEpisodes
    val id =
      saved.findId(showId = showId, sourceEpisodeId = key.sourceEpisodeId)
        ?: return@withWriteTransaction null
    saved.delete(id)
    pruneUnretained(showId)
    id
  }

  internal suspend fun saveProgress(episode: EpisodeSnapshot, progress: EpisodeProgress) =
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
    episode: EpisodeSnapshot,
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

  /** Keep one request per episode. A later automatic request cannot demote a manual download. */
  internal suspend fun requestDownload(
    episode: EpisodeSnapshot,
    origin: EpisodeDownload.Origin,
  ): Long = withWriteTransaction {
    val episodeId = ensureEpisode(episode)
    if (origin == EpisodeDownload.Origin.MANUAL) {
      queue.allowQueueDownload(episodeId)
    }
    val existing = downloads.find(episodeId)
    if (existing != null) {
      if (existing.origin != origin && origin == EpisodeDownload.Origin.MANUAL) {
        downloads.update(existing.copy(origin = origin))
      }
      return@withWriteTransaction existing.id
    }
    downloads.insert(
      EpisodeDownloadEntity(
        episodeId = episodeId,
        sourceUrl = episode.episode.enclosure.url,
        origin = origin,
      ),
    )
  }

  /** Dequeue can prune the row before the first playback write reaches the database. */
  private suspend fun playbackEpisodeId(episode: EpisodeSnapshot, episodeId: LocalEpisodeId): Long =
    if (episodes.findShowId(episodeId.value) != null) {
      episodeId.value
    } else {
      ensureEpisode(episode)
    }

  /** Reuse the episode row shared by the feed, library, downloads and playback. */
  private suspend fun ensureEpisode(snapshot: EpisodeSnapshot): Long {
    val episode = snapshot.episode
    val showId =
      podcasts.ensureShow(
        feedUrl = snapshot.feedUrl,
        podcastTitle = snapshot.podcastTitle,
        artworkUrl = snapshot.artworkUrl.takeIf { episode.artworkUrl == null },
      )
    val id =
      episodes.findEpisodeId(showId = showId, sourceEpisodeId = episode.id)
        ?: return episodes.insertEpisode(episode.toEntity(showId = showId, feedPosition = null))
    episode.link?.let { link ->
      episodes.fillMissingLink(id = id, mediaUrl = episode.enclosure.url, link = link)
    }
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
    val storedByMediaUrl by
      lazy(LazyThreadSafetyMode.NONE) {
        // A shared URL cannot identify a row after a GUID change.
        buildMap<String, EpisodeEntity?>(stored.size) {
          for (episode in stored) {
            val url = episode.enclosure.url
            put(url, if (url in this) null else episode)
          }
        }
      }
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
          ?: storedByMediaUrl[mediaUrl]?.takeIf {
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
      link = link,
    )

  private fun PodcastEpisode.encodeChapters(): String? =
    chapters.takeIf { it.isNotEmpty() }?.let { Json.encodeToString(it) }
}

/** Resolve both rows in one write transaction so a concurrent reorder cannot change the target. */
internal suspend fun RoomPodcastDatabase.moveInQueue(episode: EpisodeKey, target: EpisodeKey) =
  withWriteTransaction {
    val from = queuePosition(episode) ?: return@withWriteTransaction
    val to = queuePosition(target) ?: return@withWriteTransaction
    if (from != to) {
      queue.move(sourcePosition = from, targetPosition = to)
    }
  }

/** Look up queue positions by feed and episode ID within the caller’s transaction. */
private suspend fun RoomPodcastDatabase.queuePosition(key: EpisodeKey): Long? =
  queue.findPosition(feedUrl = key.feedUrl, sourceEpisodeId = key.sourceEpisodeId)

/** Release metadata only if the deleted request was its last owner. */
internal suspend fun RoomPodcastDatabase.removeDownload(downloadId: Long) = withWriteTransaction {
  val showId = downloads.findShowId(downloadId) ?: return@withWriteTransaction
  // Record the exclusion while the request still identifies the current episode.
  queue.excludeFromQueueDownloads(downloadId)
  downloads.delete(downloadId)
  pruneUnretained(showId)
}

/** Remove episodes before checking whether the show is empty, in the same write transaction. */
private suspend fun RoomPodcastDatabase.pruneUnretained(showId: Long) {
  episodes.deleteUnretainedEpisodes(showId)
  podcasts.deleteEmptyUnfollowedShow(showId)
}
