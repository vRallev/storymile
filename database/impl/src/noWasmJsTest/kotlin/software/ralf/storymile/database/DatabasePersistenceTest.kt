package software.ralf.storymile.database

import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import kotlin.random.Random
import kotlin.test.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okio.FileSystem

class DatabasePersistenceTest {
  @Test
  fun `disk data survives reopening and stays separate from other users and memory databases`() =
    runTest {
      val directory =
        FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "storymile-database-${Random.nextLong().toULong()}"
      FileSystem.SYSTEM.createDirectories(directory)
      val path = (directory / "podcasts.db").toString()
      val podcast = DatabaseFixture.podcast()
      val queued = podcast.episodes.map { podcast.snapshot(it) }
      val first = queued.first()
      val last = queued.last()
      val reordered = listOf(last) + queued.dropLast(1)
      val lastPlayedAt = Instant.fromEpochMilliseconds(1_000)
      try {
        val checkpoint =
          DatabaseFixture(path).use { database ->
            database.insert(podcast)
            speeds.setShowSpeed(feedUrl = podcast.feedUrl, speedTenths = 15)
            queued.forEach { queue.enqueue(it) }
            saved.save(first)
            val id = downloadDatabase.requestDownload(first, EpisodeDownload.Origin.MANUAL)
            downloadDatabase.completeDownload(downloadId = id, byteCount = 42, contentType = null)
            val delayed = downloadDatabase.requestDownload(last, EpisodeDownload.Origin.AUTOMATIC)
            downloadDatabase.updateRetry(
              downloadId = delayed,
              failure = EpisodeDownload.Failure.NETWORK,
              retryCount = 3,
              nextRetryAt = 1_800_000_020_000,
            )
            val position =
              progress.queuedProgress
                .first()
                .getValue(first.episodeKey)
                .copy(position = 7_000.milliseconds)
            progress.saveProgress(episode = first, progress = position)
            history.recordPlayback(
              episode = first,
              episodeId = position.episodeId,
              lastPlayedAt = lastPlayedAt,
            )
            queue.moveInQueue(episode = last.episodeKey, target = first.episodeKey)
            position
          }
        DatabaseFixture().use { memory ->
          assertThat(memory.podcasts.first()).isEmpty()
          assertThat(queue.queuedEpisodes.first()).isEmpty()
          assertThat(saved.savedEpisodes.first()).isEmpty()
          assertThat(history.playedEpisodes.first()).isEmpty()
          memory.insert(podcast.copy(title = "Fake mode"))
        }
        DatabaseFixture((directory / "other-user.db").toString()).use { other ->
          assertThat(other.podcasts.first()).isEmpty()
          assertThat(downloadDatabase.downloads.first()).isEmpty()
          assertThat(speeds.showSpeeds.first()).isEmpty()
          assertThat(queue.queuedEpisodes.first()).isEmpty()
          assertThat(saved.savedEpisodes.first()).isEmpty()
          assertThat(history.playedEpisodes.first()).isEmpty()
          queue.enqueue(first)
          assertThat(
              progress.queuedProgress.first().getValue(first.episodeKey).position,
            )
            .isEqualTo(0.milliseconds)
        }
        DatabaseFixture(path).use { reopened ->
          assertThat(reopened.podcasts.first()).isEqualTo(listOf(podcast))
          assertThat(speeds.showSpeeds.first()).isEqualTo(mapOf(podcast.feedUrl to 15))
          assertThat(queue.queuedEpisodes.first()).isEqualTo(reordered)
          assertThat(progress.queuedProgress.first().getValue(first.episodeKey))
            .isEqualTo(checkpoint)
          assertThat(saved.savedEpisodes.first()).isEqualTo(listOf(first))
          assertThat(history.playedEpisodes.first().single().lastPlayedAt).isEqualTo(lastPlayedAt)
          val downloads = downloadDatabase.downloads.first()
          assertThat(downloads.map { it.byteCount }).isEqualTo(listOf(null, 42L))
          assertThat(downloads.first().failure).isEqualTo(EpisodeDownload.Failure.NETWORK)
          assertThat(downloads.first().retryCount).isEqualTo(3)
          assertThat(downloads.first().nextRetryAt).isEqualTo(1_800_000_020_000L)
          assertThat(downloads.last().episodeId).isEqualTo(checkpoint.episodeId)
          history.removeFromHistory(checkpoint.episodeId)
          reopened.delete(podcast.feedUrl)
          queue.removeFromQueue(first.episodeKey)
          downloadDatabase.removeDownload(downloads.first().downloadId)
        }
        DatabaseFixture(path).use { reopened ->
          assertThat(reopened.podcasts.first()).isEmpty()
          assertThat(queue.queuedEpisodes.first()).isEqualTo(listOf(last))
          // Removing the file should not cause another transfer on startup.
          downloadDatabase.requestQueueDownloads()
          assertThat(downloadDatabase.downloads.first()).isEmpty()
          assertThat(saved.savedEpisodes.first()).isEqualTo(listOf(first))
          assertThat(history.playedEpisodes.first()).isEmpty()
        }
      } finally {
        FileSystem.SYSTEM.deleteRecursively(directory)
      }
    }
}
