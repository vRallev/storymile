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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import software.ralf.storymile.database.EpisodeDownload.Origin
import software.ralf.storymile.podcast.QueueRepository.RemovalReason

class EpisodeDownloadDatabaseTest {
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
