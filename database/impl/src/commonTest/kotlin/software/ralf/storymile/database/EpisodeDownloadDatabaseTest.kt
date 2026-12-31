package software.ralf.storymile.database

import app.cash.turbine.test
import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotEqualTo
import assertk.assertions.isNull
import kotlin.test.Test
import kotlin.time.Duration
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import software.ralf.storymile.database.EpisodeDownload.Origin
import software.ralf.storymile.podcast.EpisodeChapter
import software.ralf.storymile.podcast.QueueRepository.RemovalReason

class EpisodeDownloadDatabaseTest {
  @Test
  fun `later requests go above each batch without changing its original queue order`() = runTest {
    DatabaseFixture().use {
      val feed = DatabaseFixture.podcast()
      val episode = feed.snapshot(feed.episodes.first())
      val batch = (1..4).map { episode.copy(feedUrl = "https://feeds.test/$it.xml") }
      for (item in batch.reversed()) {
        queue.enqueue(episode = item, atFront = true)
      }
      downloadDatabase.requestQueueDownloads()
      assertThat(downloadDatabase.downloads.first().map { it.snapshot }).isEqualTo(batch)

      queue.moveInQueue(episode = batch.last().episodeKey, target = batch.first().episodeKey)
      val later = feed.snapshot(feed.episodes.last())
      queue.enqueue(later)
      downloadDatabase.requestQueueDownloads()
      downloadDatabase.requestDownload(episode, Origin.MANUAL)
      assertThat(downloadDatabase.downloads.first().map { it.snapshot })
        .isEqualTo(listOf(episode, later) + batch)
    }
  }

  @Test
  fun `requesting the queue skips existing downloads and disabling preserves completed audio`() =
    runTest {
      DatabaseFixture().use {
        val feed = DatabaseFixture.podcast()
        val first = feed.snapshot(feed.episodes.first())
        val second = feed.snapshot(feed.episodes.last())
        val manual = first.copy(feedUrl = "https://feeds.test/other.xml")
        queue.enqueue(first)
        queue.enqueue(manual)
        queue.enqueue(second)
        val id = downloadDatabase.requestDownload(manual, Origin.MANUAL)
        assertThat(downloadDatabase.queueNeedsDownloads.first()).isEqualTo(true)
        downloadDatabase.requestQueueDownloads()
        downloadDatabase.requestQueueDownloads()
        val requests = downloadDatabase.downloads.first()
        assertThat(requests.map { it.snapshot }).isEqualTo(listOf(first, second, manual))
        assertThat(requests.last().downloadId).isEqualTo(id)
        assertThat(requests.first().sourceUrl).isEqualTo(first.episode.enclosure.url)
        assertThat(downloadDatabase.queueNeedsDownloads.first()).isEqualTo(false)
        downloadDatabase.completeDownload(
          downloadId = requests.first().downloadId,
          byteCount = 42,
          contentType = null,
        )
        downloadDatabase.cancelPendingQueueDownloads()
        val retained = downloadDatabase.downloads.first()
        assertThat(retained.map { it.snapshot }).isEqualTo(listOf(first, manual))
        assertThat(retained.first().byteCount).isEqualTo(42L)
        assertThat(downloadDatabase.queueNeedsDownloads.first()).isEqualTo(true)
      }
    }

  @Test
  fun `deleting a download excludes just that queue entry until removal and requeue`() = runTest {
    DatabaseFixture().use {
      val feed = DatabaseFixture.podcast()
      val episode = feed.snapshot(feed.episodes.first())
      val other = episode.copy(feedUrl = "https://feeds.test/other.xml")
      queue.enqueue(episode)
      downloadDatabase.requestQueueDownloads()
      downloadDatabase.removeDownload(downloadDatabase.downloads.first().single().downloadId)
      queue.enqueue(episode)
      queue.enqueue(other)
      queue.moveInQueue(episode = episode.episodeKey, target = other.episodeKey)
      downloadDatabase.requestQueueDownloads()
      assertThat(downloadDatabase.downloads.first().single().snapshot).isEqualTo(other)
      assertThat(downloadDatabase.queueNeedsDownloads.first()).isEqualTo(false)

      queue.removeFromQueue(episode.episodeKey)
      queue.enqueue(episode)
      downloadDatabase.requestQueueDownloads()
      assertThat(downloadDatabase.downloads.first().first().snapshot).isEqualTo(episode)
    }
  }

  @Test
  fun `clearing exclusions restores every missing queue download and keeps completed files`() =
    runTest {
      DatabaseFixture().use {
        val feed = DatabaseFixture.podcast()
        val first = feed.snapshot(feed.episodes.first())
        val second = feed.snapshot(feed.episodes.last())
        val saved = first.copy(feedUrl = "https://feeds.test/other.xml")
        queue.enqueue(saved)
        val id = downloadDatabase.requestDownload(saved, Origin.MANUAL)
        downloadDatabase.completeDownload(downloadId = id, byteCount = 42, contentType = null)
        val completed = downloadDatabase.downloads.first().single()
        for (episode in listOf(first, second)) {
          queue.enqueue(episode)
          val request = downloadDatabase.requestDownload(episode, Origin.AUTOMATIC)
          downloadDatabase.removeDownload(request)
        }
        assertThat(downloadDatabase.queueNeedsDownloads.first()).isEqualTo(false)

        downloadDatabase.clearQueueDownloadExclusions()
        assertThat(downloadDatabase.queueNeedsDownloads.first()).isEqualTo(true)
        downloadDatabase.requestQueueDownloads()
        val downloads = downloadDatabase.downloads.first()
        assertThat(downloads.map { it.snapshot }).isEqualTo(listOf(first, second, saved))
        assertThat(downloads.last()).isEqualTo(completed)
      }
    }

  @Test
  fun `a manual request keeps an automatic download even if automation requests it again`() =
    runTest {
      DatabaseFixture().use {
        val feed = DatabaseFixture.podcast()
        val episode = feed.snapshot(feed.episodes.last())
        val other = episode.copy(feedUrl = "https://feeds.test/other.xml")
        downloadDatabase.downloads.test {
          assertThat(awaitItem()).isEmpty()
          val id = downloadDatabase.requestDownload(episode, Origin.AUTOMATIC)
          val pending = awaitItem().single()
          assertThat(pending.origin).isEqualTo(Origin.AUTOMATIC)
          assertThat(pending.byteCount).isNull()
          downloadDatabase.completeDownload(
            downloadId = id,
            byteCount = 6_000_000_000L,
            contentType = "audio/mpeg",
          )
          val ready = pending.copy(byteCount = 6_000_000_000L, contentType = "audio/mpeg")
          assertThat(awaitItem()).isEqualTo(listOf(ready))

          // The same GUID and URL in a different feed identify a different download.
          downloadDatabase.requestDownload(other, Origin.MANUAL)
          val newer = awaitItem().first()
          assertThat(newer.snapshot).isEqualTo(other)
          assertThat(downloadDatabase.requestDownload(episode, Origin.MANUAL)).isEqualTo(id)
          val expected = listOf(newer, ready.copy(origin = Origin.MANUAL))
          assertThat(awaitItem()).isEqualTo(expected)
          assertThat(downloadDatabase.requestDownload(episode, Origin.AUTOMATIC)).isEqualTo(id)
          assertThat(downloadDatabase.downloads.first()).isEqualTo(expected)
          downloadDatabase.resetDownload(id)
          assertThat(awaitItem()).isEqualTo(listOf(newer, pending.copy(origin = Origin.MANUAL)))
        }
      }
    }

  @Test
  fun `promotion keeps a failure and completion ignores a late failure`() = runTest {
    DatabaseFixture().use {
      val feed = DatabaseFixture.podcast()
      val episode = feed.snapshot(feed.episodes.first())
      queue.enqueue(episode)
      downloadDatabase.requestQueueDownloads()
      val pending = downloadDatabase.downloads.first().single()
      val id = pending.downloadId
      downloadDatabase.failDownload(id, EpisodeDownload.Failure.INVALID_RESPONSE)
      downloadDatabase.requestDownload(episode, Origin.MANUAL)
      val manual = pending.copy(origin = Origin.MANUAL)
      assertThat(downloadDatabase.downloads.first().single())
        .isEqualTo(manual.copy(failure = EpisodeDownload.Failure.INVALID_RESPONSE))

      downloadDatabase.completeDownload(downloadId = id, byteCount = 100, contentType = null)
      downloadDatabase.failDownload(id, EpisodeDownload.Failure.STORAGE)
      assertThat(downloadDatabase.downloads.first().single())
        .isEqualTo(manual.copy(byteCount = 100))
    }
  }

  @Test
  fun `a queue batch reflects feed edits between completions`() = runTest {
    DatabaseFixture().use { database ->
      val original = DatabaseFixture.podcast()
      val chapter = EpisodeChapter(title = "Intro", start = Duration.ZERO)
      val feed =
        original.copy(episodes = original.episodes.map { it.copy(chapters = listOf(chapter)) })
      database.insert(feed)
      for (item in feed.episodes) {
        queue.enqueue(feed.snapshot(item))
      }
      downloadDatabase.requestQueueDownloads()
      downloadDatabase.downloads.test {
        val (first, second) = awaitItem()
        downloadDatabase.completeDownload(
          downloadId = first.downloadId,
          byteCount = 1,
          contentType = null,
        )
        val complete = first.copy(byteCount = 1)
        assertThat(awaitItem()).isEqualTo(listOf(complete, second))

        val edited =
          feed.episodes.last().copy(chapters = listOf(chapter.copy(title = "Correction")))
        database.insert(feed.copy(episodes = listOf(feed.episodes.first(), edited)))
        val revised = second.copy(snapshot = feed.snapshot(edited))
        assertThat(awaitItem()).isEqualTo(listOf(complete, revised))
        downloadDatabase.completeDownload(
          downloadId = second.downloadId,
          byteCount = 2,
          contentType = null,
        )
        assertThat(awaitItem()).isEqualTo(listOf(complete, revised.copy(byteCount = 2)))
      }
    }
  }

  @Test
  fun `downloads retain episode details and the original source until removal`() = runTest {
    DatabaseFixture().use { database ->
      val feed = DatabaseFixture.podcast()
      val episode = feed.episodes.first()
      val snapshot = feed.snapshot(episode)
      database.insert(feed)
      queue.enqueue(snapshot)
      val episodeId = progress.queuedProgress.first().getValue(snapshot.episodeKey).episodeId
      val id = downloadDatabase.requestDownload(snapshot, Origin.MANUAL)
      val renamed = episode.copy(id = "new-guid")
      database.insert(feed.copy(episodes = listOf(renamed)))
      val updated =
        renamed.copy(enclosure = renamed.enclosure.copy(url = "https://media.test/new.mp3"))
      database.insert(feed.copy(episodes = listOf(updated)))
      val refreshed = feed.snapshot(updated)
      database.delete(feed.feedUrl)
      queue.removeFromQueue(refreshed.episodeKey, RemovalReason.PLAYBACK_FINISHED)
      val retained = downloadDatabase.downloads.first().single()
      assertThat(retained.episodeId).isEqualTo(episodeId)
      assertThat(retained.snapshot).isEqualTo(refreshed)
      assertThat(retained.sourceUrl).isEqualTo(episode.enclosure.url)

      downloadDatabase.removeDownload(id)
      assertThat(downloadDatabase.downloads.first()).isEmpty()
      queue.enqueue(refreshed)
      val newId = progress.queuedProgress.first().getValue(refreshed.episodeKey).episodeId
      assertThat(newId).isNotEqualTo(episodeId)
    }
  }

  @Test
  fun `explicit removal deletes manual downloads and completion deletes only automatic copies`() =
    runTest {
      DatabaseFixture().use {
        val feed = DatabaseFixture.podcast()
        val first = feed.snapshot(feed.episodes.first())
        val second = first.copy(feedUrl = "https://feeds.test/another.xml")
        queue.enqueue(first)
        queue.enqueue(second)
        downloadDatabase.requestDownload(first, Origin.AUTOMATIC)
        val manual = downloadDatabase.requestDownload(second, Origin.AUTOMATIC)
        downloadDatabase.requestDownload(second, Origin.MANUAL)
        queue.removeFromQueue(first.episodeKey, RemovalReason.PLAYBACK_FINISHED)
        queue.removeFromQueue(second.episodeKey, RemovalReason.PLAYBACK_FINISHED)
        // A duplicate removal must not delete an unqueued download.
        queue.removeFromQueue(second.episodeKey)
        assertThat(downloadDatabase.downloads.first().single().downloadId).isEqualTo(manual)

        queue.enqueue(second)
        queue.removeFromQueue(second.episodeKey)
        assertThat(downloadDatabase.downloads.first()).isEmpty()
      }
    }

  @Test
  fun `a late callback cannot complete or delete a replacement download`() = runTest {
    DatabaseFixture().use {
      val feed = DatabaseFixture.podcast()
      val episode = feed.snapshot(feed.episodes.first())
      queue.enqueue(episode)
      val oldId = downloadDatabase.requestDownload(episode, Origin.MANUAL)
      downloadDatabase.removeDownload(oldId)
      val id = downloadDatabase.requestDownload(episode, Origin.MANUAL)
      assertThat(id).isNotEqualTo(oldId)
      downloadDatabase.completeDownload(downloadId = oldId, byteCount = 42, contentType = null)
      downloadDatabase.removeDownload(oldId)
      assertFailure {
        downloadDatabase.completeDownload(downloadId = id, byteCount = 0, contentType = null)
      }
        .isInstanceOf<IllegalArgumentException>()
      assertThat(downloadDatabase.downloads.first().single().byteCount).isNull()
      assertThat(queue.queuedEpisodes.first()).isEqualTo(listOf(episode))
    }
  }
}
