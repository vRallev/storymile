package software.ralf.storymile.database

import app.cash.turbine.test
import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isNotEqualTo
import kotlin.test.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

class EpisodeProgressDatabaseTest {
  @Test
  fun `queue progress distinguishes feeds and accepts a backward seek`() = runTest {
    DatabaseFixture().use {
      val podcast = DatabaseFixture.podcast()
      val first = podcast.snapshot(podcast.episodes.first())
      val other = first.copy(feedUrl = "https://feeds.test/other.xml")
      val firstKey = first.episodeKey
      val otherKey = other.episodeKey
      progress.queuedProgress.test {
        assertThat(awaitItem()).isEmpty()
        queue.enqueue(first)
        val unplayed = awaitItem().getValue(firstKey)
        assertThat(unplayed.position).isEqualTo(0.milliseconds)
        assertThat(unplayed.isCompleted).isEqualTo(false)
        queue.enqueue(other)
        val otherProgress = awaitItem().getValue(otherKey)
        assertThat(otherProgress.episodeId).isNotEqualTo(unplayed.episodeId)
        val checkpoint = unplayed.copy(position = 8_000.milliseconds)
        progress.saveProgress(episode = first, progress = checkpoint)
        assertThat(awaitItem()).isEqualTo(mapOf(firstKey to checkpoint, otherKey to otherProgress))
        val earlier = checkpoint.copy(position = 3_000.milliseconds)
        progress.saveProgress(episode = first, progress = earlier)
        assertThat(awaitItem()).isEqualTo(mapOf(firstKey to earlier, otherKey to otherProgress))
      }
    }
  }

  @Test
  fun `checkpoints use the original episode row across a feed refresh and queue removal`() =
    runTest {
      DatabaseFixture().use { database ->
        val podcast = DatabaseFixture.podcast()
        val episode = podcast.episodes.first()
        val queued = podcast.snapshot(episode)
        database.insert(podcast)
        queue.enqueue(queued)
        val initial = progress.queuedProgress.first().getValue(queued.episodeKey)
        progress.saveProgress(
          episode = queued,
          progress = initial.copy(position = 5_000.milliseconds),
        )
        val updated = episode.copy(id = "updated-id")
        database.insert(podcast.copy(episodes = listOf(updated)))
        database.delete(podcast.feedUrl)
        queue.removeFromQueue(queued.episodeKey.copy(sourceEpisodeId = updated.id))
        assertThat(progress.queuedProgress.first()).isEmpty()

        val refreshed = podcast.snapshot(updated)
        assertThat(progress.storedProgress.first())
          .isEqualTo(mapOf(refreshed.episodeKey to initial.copy(position = 5_000.milliseconds)))

        val completed = initial.copy(position = 123_456.milliseconds, isCompleted = true)
        progress.saveProgress(episode = queued, progress = completed)
        assertThat(progress.storedProgress.first())
          .isEqualTo(mapOf(refreshed.episodeKey to completed))
        queue.enqueue(refreshed)
        assertThat(progress.queuedProgress.first())
          .isEqualTo(mapOf(refreshed.episodeKey to completed))
      }
    }

  @Test
  fun `first checkpoint restores an episode pruned by dequeue without changing another episode with the same URL`() =
    runTest {
      DatabaseFixture().use {
        val podcast = DatabaseFixture.podcast()
        val queued = podcast.snapshot(podcast.episodes.first())
        val other = queued.copy(episode = queued.episode.copy(id = "same-audio"))
        queue.enqueue(queued)
        queue.enqueue(other)
        val key = queued.episodeKey
        val otherKey = other.episodeKey
        val initial = progress.queuedProgress.first()
        val checkpoint = initial.getValue(key).copy(position = 3_000.milliseconds)
        queue.removeFromQueue(queued.episodeKey)
        progress.saveProgress(episode = queued, progress = checkpoint)
        queue.enqueue(queued)
        val restored = progress.queuedProgress.first()
        assertThat(restored.getValue(key).position).isEqualTo(checkpoint.position)
        assertThat(restored.getValue(otherKey)).isEqualTo(initial.getValue(otherKey))
      }
    }
}
