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
      val first =
        DatabaseFixture.queuedEpisode(podcast = podcast, episode = podcast.episodes.first())
      val other = first.copy(feedUrl = "https://feeds.test/other.xml")
      val firstKey = first.feedUrl to first.episode.id
      val otherKey = other.feedUrl to other.episode.id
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
        val queued = DatabaseFixture.queuedEpisode(podcast = podcast, episode = episode)
        database.insert(podcast)
        queue.enqueue(queued)
        val initial = progress.queuedProgress.first().getValue(podcast.feedUrl to episode.id)
        progress.saveProgress(
          episode = queued,
          progress = initial.copy(position = 5_000.milliseconds),
        )
        val updated = episode.copy(id = "updated-id")
        database.insert(podcast.copy(episodes = listOf(updated)))
        database.delete(podcast.feedUrl)
        queue.removeFromQueue(feedUrl = queued.feedUrl, episodeId = updated.id)
        assertThat(progress.queuedProgress.first()).isEmpty()

        val completed = initial.copy(position = 123_456.milliseconds, isCompleted = true)
        progress.saveProgress(episode = queued, progress = completed)
        queue.enqueue(DatabaseFixture.queuedEpisode(podcast = podcast, episode = updated))
        assertThat(progress.queuedProgress.first())
          .isEqualTo(mapOf((podcast.feedUrl to updated.id) to completed))
      }
    }

  @Test
  fun `first checkpoint restores an episode pruned by dequeue without changing another episode with the same URL`() =
    runTest {
      DatabaseFixture().use {
        val podcast = DatabaseFixture.podcast()
        val queued =
          DatabaseFixture.queuedEpisode(podcast = podcast, episode = podcast.episodes.first())
        val other = queued.copy(episode = queued.episode.copy(id = "same-audio"))
        queue.enqueue(queued)
        queue.enqueue(other)
        val key = queued.feedUrl to queued.episode.id
        val otherKey = other.feedUrl to other.episode.id
        val initial = progress.queuedProgress.first()
        val checkpoint = initial.getValue(key).copy(position = 3_000.milliseconds)
        queue.removeFromQueue(feedUrl = queued.feedUrl, episodeId = queued.episode.id)
        progress.saveProgress(episode = queued, progress = checkpoint)
        queue.enqueue(queued)
        val restored = progress.queuedProgress.first()
        assertThat(restored.getValue(key).position).isEqualTo(checkpoint.position)
        assertThat(restored.getValue(otherKey)).isEqualTo(initial.getValue(otherKey))
      }
    }
}
