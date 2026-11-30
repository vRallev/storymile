package software.ralf.storymile

import software.ralf.app.platform.inject.robot.ContributesRobot
import software.ralf.app.platform.robot.Robot
import software.ralf.storymile.podcast.FakePodcasts
import software.ralf.storymile.podcast.QueueRepository
import software.ralf.storymile.user.UserScope

/** Sets up queue playback through the same repository as the Library. */
@ContributesRobot(UserScope::class)
class QueueRobot(private val queue: QueueRepository) : Robot {
  /** Appends bundled episodes with local artwork in the supplied order. */
  fun addSamples(vararg titles: String) {
    titles.forEach { title ->
      queue.save(FakePodcasts.queue.single { it.episode.title == title })
    }
  }
}
