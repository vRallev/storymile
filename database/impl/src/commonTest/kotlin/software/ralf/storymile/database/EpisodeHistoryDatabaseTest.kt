package software.ralf.storymile.database

import app.cash.turbine.test
import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isNotEqualTo
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.podcast.PlayedEpisode

class EpisodeHistoryDatabaseTest {
  @Test
  fun `replaying one of two episodes with the same GUID moves only that episode to the top`() =
    runTest {
      DatabaseFixture().use {
        val feed = DatabaseFixture.podcast()
        val first = feed.snapshot(feed.episodes.last())
        val second = first.copy(feedUrl = "https://feeds.test/other.xml")
        queue.enqueue(first)
        queue.enqueue(second)
        val ids = progress.queuedProgress.first()
        val firstId = ids.getValue(first.episodeKey).episodeId
        val secondId = ids.getValue(second.episodeKey).episodeId
        val start = Instant.fromEpochMilliseconds(2_000)
        val expected = PlayedEpisode(episodeId = firstId, lastPlayedAt = start, snapshot = first)
        val other = expected.copy(episodeId = secondId, snapshot = second)

        history.playedEpisodes.test {
          assertThat(awaitItem()).isEmpty()
          history.recordPlayback(episode = first, episodeId = firstId, lastPlayedAt = start)
          assertThat(awaitItem()).isEqualTo(listOf(expected))
          history.recordPlayback(episode = second, episodeId = secondId, lastPlayedAt = start)
          assertThat(awaitItem()).isEqualTo(listOf(other, expected))

          // A wall-clock correction does not change which episode played most recently.
          val replay = start - 1.seconds
          history.recordPlayback(episode = first, episodeId = firstId, lastPlayedAt = replay)
          assertThat(awaitItem()).isEqualTo(listOf(expected.copy(lastPlayedAt = replay), other))
          history.removeFromHistory(firstId)
          assertThat(awaitItem()).isEqualTo(listOf(other))
          assertThat(queue.queuedEpisodes.first()).isEqualTo(listOf(first, second))
        }
      }
    }

  @Test
  fun `history retains details across feed changes and dequeue until its last reference is removed`() =
    runTest {
      DatabaseFixture().use { database ->
        val feed = DatabaseFixture.podcast()
        val queued = feed.snapshot(feed.episodes.first())
        database.insert(feed)
        queue.enqueue(queued)
        val id = progress.queuedProgress.first().getValue(queued.episodeKey).episodeId
        val start = Instant.fromEpochMilliseconds(2_000)
        val refreshed = queued.episode.copy(id = "new-guid", title = "Updated title")
        database.insert(feed.copy(episodes = listOf(refreshed)))
        // The playback event still carries the old GUID. Its local ID follows the refresh.
        history.recordPlayback(episode = queued, episodeId = id, lastPlayedAt = start)
        database.delete(feed.feedUrl)
        queue.removeFromQueue(EpisodeKey(feedUrl = feed.feedUrl, sourceEpisodeId = refreshed.id))
        val retained = history.playedEpisodes.first().single()
        assertThat(retained.snapshot.episode).isEqualTo(refreshed)
        assertThat(retained.snapshot.artworkUrl).isEqualTo(refreshed.artworkUrl)
        assertThat(retained.episodeId).isEqualTo(id)

        history.removeFromHistory(id)
        assertThat(history.playedEpisodes.first()).isEmpty()
        val requeued = queued.copy(episode = refreshed)
        queue.enqueue(requeued)
        val newId = progress.queuedProgress.first().getValue(requeued.episodeKey).episodeId
        assertThat(newId).isNotEqualTo(id)
      }
    }

  @Test
  fun `late playback start restores metadata and later checkpoints keep a removed entry private`() =
    runTest {
      DatabaseFixture().use {
        val feed = DatabaseFixture.podcast()
        val queued = feed.snapshot(feed.episodes.first())
        queue.enqueue(queued)
        val original = progress.queuedProgress.first().getValue(queued.episodeKey)
        queue.removeFromQueue(queued.episodeKey)
        history.recordPlayback(
          episode = queued,
          episodeId = original.episodeId,
          lastPlayedAt = Instant.fromEpochMilliseconds(1_000),
        )
        val restored = history.playedEpisodes.first().single()
        assertThat(restored.snapshot).isEqualTo(queued)

        saved.save(queued)
        progress.saveProgress(episode = queued, progress = original.copy(position = 4.seconds))
        history.removeFromHistory(restored.episodeId)
        progress.saveProgress(episode = queued, progress = original.copy(position = 6.seconds))
        assertThat(history.playedEpisodes.first()).isEmpty()
        assertThat(saved.savedEpisodes.first()).isEqualTo(listOf(queued))
        queue.enqueue(queued)
        assertThat(progress.queuedProgress.first().getValue(queued.episodeKey).position)
          .isEqualTo(6.seconds)
      }
    }
}
