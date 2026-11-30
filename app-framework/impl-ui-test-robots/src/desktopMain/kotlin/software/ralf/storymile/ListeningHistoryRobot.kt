package software.ralf.storymile

import java.time.ZonedDateTime
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import software.ralf.app.platform.inject.robot.ContributesRobot
import software.ralf.app.platform.robot.Robot
import software.ralf.storymile.database.EpisodeHistoryDatabase
import software.ralf.storymile.database.EpisodeProgressDatabase
import software.ralf.storymile.database.EpisodeQueueDatabase
import software.ralf.storymile.podcast.FakePodcasts
import software.ralf.storymile.user.UserScope

/** Seeds listening history with bundled artwork and episode details. */
@ContributesRobot(UserScope::class)
class ListeningHistoryRobot(
  private val history: EpisodeHistoryDatabase,
  private val queue: EpisodeQueueDatabase,
  private val progress: EpisodeProgressDatabase,
) : Robot {
  /** Records four episodes across three local dates, then leaves the queue empty. */
  fun seed() = runBlocking {
    withTimeout(10_000) {
      val now = ZonedDateTime.now()
      val plays =
        listOf(
          1 to now.minusDays(3),
          7 to now.minusDays(1).withHour(9),
          4 to now.minusDays(1).withHour(15),
          8 to now,
        )
      plays.forEach { (number, time) ->
        val episode = FakePodcasts.queue.single { it.episode.id == "test-episode-$number" }
        queue.enqueue(episode)
        val id = progress.queuedProgress.first().getValue(episode.episodeKey).episodeId
        history.recordPlayback(
          episode = episode,
          episodeId = id,
          lastPlayedAt = Instant.fromEpochMilliseconds(time.toInstant().toEpochMilli()),
        )
        queue.removeFromQueue(feedUrl = episode.feedUrl, episodeId = episode.episode.id)
      }
    }
  }
}
