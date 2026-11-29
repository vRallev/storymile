package software.ralf.storymile.database

import app.cash.turbine.test
import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import kotlin.test.Test
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

class ShowPlaybackSpeedDatabaseTest {
  @Test
  fun `a speed outlives library entries and resets independently for each show`() = runTest {
    DatabaseFixture().use { database ->
      val podcast = DatabaseFixture.podcast()
      val other = podcast.copy(feedUrl = "https://feeds.test/other.xml")
      val queued =
        DatabaseFixture.queuedEpisode(podcast = podcast, episode = podcast.episodes.first())
      speeds.showSpeeds.test {
        assertThat(awaitItem()).isEmpty()
        speeds.setShowSpeed(feedUrl = podcast.feedUrl, speedTenths = 12)
        assertThat(awaitItem()).isEqualTo(mapOf(podcast.feedUrl to 12))
        speeds.setShowSpeed(feedUrl = other.feedUrl, speedTenths = 8)
        val overrides = mapOf(podcast.feedUrl to 12, other.feedUrl to 8)
        assertThat(awaitItem()).isEqualTo(overrides)
        assertThat(database.podcasts.first()).isEmpty()

        queue.enqueue(queued)
        assertThat(queue.queuedEpisodes.first().single()).isEqualTo(queued)
        database.insert(podcast)
        database.insert(podcast.copy(title = "Updated show"))
        database.delete(podcast.feedUrl)
        queue.removeFromQueue(feedUrl = podcast.feedUrl, episodeId = queued.episode.id)
        assertThat(speeds.showSpeeds.first()).isEqualTo(overrides)

        speeds.setShowSpeed(feedUrl = podcast.feedUrl, speedTenths = null)
        assertThat(awaitItem()).isEqualTo(mapOf(other.feedUrl to 8))
      }
    }
  }
}
