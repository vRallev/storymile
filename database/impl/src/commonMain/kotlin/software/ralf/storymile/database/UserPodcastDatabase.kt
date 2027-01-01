package software.ralf.storymile.database

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.Scoped
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.podcast.EpisodeProgress
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.LocalEpisodeId
import software.ralf.storymile.podcast.PlayedEpisode
import software.ralf.storymile.podcast.PodcastFeed
import software.ralf.storymile.podcast.QueueRepository.RemovalReason
import software.ralf.storymile.storage.Storage
import software.ralf.storymile.user.UserScope
import software.ralf.storymile.util.ExclusiveResourceOwners
import software.ralf.storymile.util.runChildOperation

@Inject
@SingleIn(UserScope::class)
@ContributesBinding(UserScope::class, binding = binding<PodcastDatabase>())
@ContributesBinding(UserScope::class, binding = binding<EpisodeQueueDatabase>())
@ContributesBinding(UserScope::class, binding = binding<SavedEpisodeDatabase>())
@ContributesBinding(UserScope::class, binding = binding<EpisodeProgressDatabase>())
@ContributesBinding(UserScope::class, binding = binding<EpisodeHistoryDatabase>())
@ContributesBinding(UserScope::class, binding = binding<EpisodeDownloadDatabase>())
@ContributesBinding(UserScope::class, binding = binding<ShowPlaybackSpeedDatabase>())
@ContributesIntoSet(UserScope::class, binding = binding<@ForScope(UserScope::class) Scoped>())
class UserPodcastDatabase(
  @ForScope(UserScope::class) private val storage: Storage,
  @ForScope(UserScope::class) private val coroutineScope: CoroutineScope,
  private val platform: DatabasePlatform,
) :
  PodcastDatabase,
  EpisodeQueueDatabase,
  SavedEpisodeDatabase,
  EpisodeProgressDatabase,
  EpisodeHistoryDatabase,
  EpisodeDownloadDatabase,
  ShowPlaybackSpeedDatabase,
  Scoped {
  private val database = CompletableDeferred<Session>()

  override val podcasts: Flow<List<PodcastFeed>> = channelFlow {
    operation { it.podcasts.observe().collect { rows -> send(rows.map { it.toPodcast() }) } }
  }
    .distinctUntilChanged()

  override val queuedEpisodes: Flow<List<EpisodeSnapshot>> = channelFlow {
    operation { it.queue.observe().collect { rows -> send(rows.map { it.toSnapshot() }) } }
  }
    .distinctUntilChanged()

  override val savedEpisodes: Flow<List<EpisodeSnapshot>> = channelFlow {
    operation {
      it.savedEpisodes.observe().collect { rows -> send(rows.map { it.toSnapshot() }) }
    }
  }
    .distinctUntilChanged()

  override val queuedProgress: Flow<Map<EpisodeKey, EpisodeProgress>> = channelFlow {
    operation {
      it.episodeProgress.observeQueued().collect { rows ->
        send(rows.associate { row -> row.key to row.toProgress() })
      }
    }
  }
    .distinctUntilChanged()

  override val storedProgress: Flow<Map<EpisodeKey, EpisodeProgress>> = channelFlow {
    operation {
      it.episodeProgress.observeStored().collect { rows ->
        send(rows.associate { row -> row.key to row.toProgress() })
      }
    }
  }
    .distinctUntilChanged()

  override val showSpeeds: Flow<Map<String, Int>> = channelFlow {
    operation { it.podcasts.observeShowSpeeds().collect { speeds -> send(speeds) } }
  }
    .distinctUntilChanged()

  override val playedEpisodes: Flow<List<PlayedEpisode>> = channelFlow {
    operation { it.history.observe().collect { rows -> send(rows.map { it.toPlayedEpisode() }) } }
  }
    .distinctUntilChanged()

  override val downloads: Flow<List<EpisodeDownload>> = channelFlow {
    operation { database ->
      val mapper = DownloadRows()
      database.downloads.observe().collect { rows -> send(mapper.map(rows)) }
    }
  }
    .distinctUntilChanged()

  override fun onEnterScope(scope: Scope) {
    coroutineScope.launch {
      var opened: RoomPodcastDatabase? = null
      try {
        val path = storage.databasePath("podcasts")
        if (path != null) {
          owners.claim(key = path, owner = coroutineContext.job).forEach { it.join() }
        }
        // Let canceled Room operations finish rolling back before closing the database.
        supervisorScope {
          val room = platform.open(path = path, coroutineContext = coroutineContext)
          opened = room
          database.complete(Session(database = room, scope = this))
          awaitCancellation()
        }
      } catch (exception: Throwable) {
        database.completeExceptionally(exception)
        if (exception is CancellationException) {
          throw exception
        }
      } finally {
        opened?.let { withContext(NonCancellable) { platform.close(it) } }
      }
    }
  }

  override suspend fun insert(podcast: PodcastFeed) = operation { it.follow(podcast) }

  override suspend fun delete(feedUrl: String) = operation { it.unfollow(feedUrl) }

  override suspend fun setShowSpeed(feedUrl: String, speedTenths: Int?) = operation {
    it.podcasts.setShowSpeed(feedUrl = feedUrl, speedTenths = speedTenths)
  }

  override suspend fun enqueue(
    episode: EpisodeSnapshot,
    preferredPosition: Long?,
    atFront: Boolean,
  ) = operation {
    it.enqueue(queued = episode, position = preferredPosition, atFront = atFront)
  }

  override suspend fun enqueueNext(episode: EpisodeSnapshot, current: EpisodeKey?) = operation {
    it.enqueueNext(episode = episode, current = current)
  }

  override suspend fun removeFromQueue(key: EpisodeKey, reason: RemovalReason) = operation {
    it.removeFromQueue(key, reason)
  }

  override suspend fun moveInQueue(episode: EpisodeKey, target: EpisodeKey) = operation {
    it.moveInQueue(episode = episode, target = target)
  }

  override suspend fun save(episode: EpisodeSnapshot, previousId: Long?) = operation {
    it.save(saved = episode, previousId = previousId)
  }

  override suspend fun removeSavedEpisode(key: EpisodeKey) = operation {
    it.removeSavedEpisode(key)
  }

  override suspend fun saveProgress(episode: EpisodeSnapshot, progress: EpisodeProgress) =
    operation {
      it.saveProgress(episode = episode, progress = progress)
    }

  override suspend fun recordPlayback(
    episode: EpisodeSnapshot,
    episodeId: LocalEpisodeId,
    lastPlayedAt: Instant,
  ) = operation {
    it.recordPlayback(episode = episode, episodeId = episodeId, lastPlayedAt = lastPlayedAt)
  }

  override suspend fun removeFromHistory(episodeId: LocalEpisodeId) = operation {
    it.removeFromHistory(episodeId)
  }

  override val queueNeedsDownloads: Flow<Boolean> = channelFlow {
    operation { it.queue.observeQueueNeedsDownloads().collect { needed -> send(needed) } }
  }

  override suspend fun clearQueueDownloadExclusions() = operation {
    it.queue.clearQueueDownloadExclusions()
  }

  override suspend fun requestQueueDownloads() = operation {
    it.downloads.requestQueued(EpisodeDownload.Origin.AUTOMATIC)
  }

  override suspend fun cancelPendingQueueDownloads() = operation {
    it.downloads.cancelPendingQueued(EpisodeDownload.Origin.AUTOMATIC)
  }

  override suspend fun requestDownload(episode: EpisodeSnapshot, origin: EpisodeDownload.Origin) =
    operation {
      it.requestDownload(episode = episode, origin = origin)
    }

  override suspend fun completeDownload(downloadId: Long, byteCount: Long, contentType: String?) =
    operation {
      require(byteCount > 0) { "Downloaded audio must not be empty." }
      it.downloads.complete(
        downloadId = downloadId,
        byteCount = byteCount,
        contentType = contentType,
      )
    }

  override suspend fun failDownload(downloadId: Long, failure: EpisodeDownload.Failure) =
    operation {
      it.downloads.fail(downloadId, failure)
    }

  override suspend fun resetDownload(downloadId: Long) = operation {
    it.downloads.reset(downloadId)
  }

  override suspend fun removeDownload(downloadId: Long) = operation {
    it.removeDownload(downloadId)
  }

  private suspend fun <T> operation(block: suspend (RoomPodcastDatabase) -> T): T {
    coroutineScope.coroutineContext.ensureActive()
    currentCoroutineContext().ensureActive()
    val session = database.await()
    return session.scope.runChildOperation { block(session.database) }
  }

  private companion object {
    val owners = ExclusiveResourceOwners("Database path")
  }

  private data class Session(val database: RoomPodcastDatabase, val scope: CoroutineScope)
}
