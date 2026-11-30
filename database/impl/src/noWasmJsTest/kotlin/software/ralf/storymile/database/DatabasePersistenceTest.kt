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
      val queued =
        podcast.episodes.map { DatabaseFixture.queuedEpisode(podcast = podcast, episode = it) }
      val first = queued.first()
      val last = queued.last()
      val reordered = listOf(last) + queued.dropLast(1)
      val savedEpisode = DatabaseFixture.savedEpisode(podcast = podcast, episode = first.episode)
      val lastPlayedAt = Instant.fromEpochMilliseconds(1_000)
      try {
        val checkpoint =
          DatabaseFixture(path).use { database ->
            database.insert(podcast)
            speeds.setShowSpeed(feedUrl = podcast.feedUrl, speedTenths = 15)
            queued.forEach { queue.enqueue(it) }
            saved.save(savedEpisode)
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
            queue.moveInQueue(
              feedUrl = last.feedUrl,
              episodeId = last.episode.id,
              targetFeedUrl = first.feedUrl,
              targetEpisodeId = first.episode.id,
            )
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
          assertThat(saved.savedEpisodes.first()).isEqualTo(listOf(savedEpisode))
          assertThat(history.playedEpisodes.first().single().lastPlayedAt).isEqualTo(lastPlayedAt)
          history.removeFromHistory(checkpoint.episodeId)
          reopened.delete(podcast.feedUrl)
          queue.removeFromQueue(feedUrl = first.feedUrl, episodeId = first.episode.id)
        }
        DatabaseFixture(path).use { reopened ->
          assertThat(reopened.podcasts.first()).isEmpty()
          assertThat(queue.queuedEpisodes.first()).isEqualTo(listOf(last))
          assertThat(saved.savedEpisodes.first()).isEqualTo(listOf(savedEpisode))
          assertThat(history.playedEpisodes.first()).isEmpty()
        }
      } finally {
        FileSystem.SYSTEM.deleteRecursively(directory)
      }
    }
}
