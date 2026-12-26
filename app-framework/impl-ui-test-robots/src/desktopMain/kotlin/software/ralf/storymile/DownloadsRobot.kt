package software.ralf.storymile

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import software.ralf.app.platform.inject.robot.ContributesRobot
import software.ralf.app.platform.robot.Robot
import software.ralf.storymile.downloads.DownloadRepository
import software.ralf.storymile.downloads.DownloadRepository.Status
import software.ralf.storymile.downloads.DownloadRepositoryImpl
import software.ralf.storymile.downloads.testing.FakeDownloadRepository
import software.ralf.storymile.podcast.FakePodcasts
import software.ralf.storymile.user.UserScope

/** Keeps Desktop UI tests independent of transfer timing and audio servers. */
@SingleIn(UserScope::class)
@ContributesBinding(
  UserScope::class,
  binding = binding<DownloadRepository>(),
  replaces = [DownloadRepositoryImpl::class],
)
class TestDownloadRepository : FakeDownloadRepository()

/** Controls transfers without changing the profile's download access. */
@ContributesRobot(UserScope::class)
class DownloadsRobot(private val downloads: TestDownloadRepository) : Robot {
  /** Simulates completed downloads retained from an earlier session. */
  fun addSamples(count: Int = 3) {
    FakePodcasts.queue.take(count).asReversed().forEach { downloads.download(it) }
    completePending()
  }

  /** Completes current requests so the UI can react to the saved files. */
  fun completePending() {
    val current = downloads.state.value
    downloads.setState(
      current.copy(
        downloads =
          current.downloads.map {
            if (it.status == Status.Pending) {
              it.copy(status = Status.Complete(byteCount = 36_500_000L, contentType = "audio/mpeg"))
            } else {
              it
            }
          },
      ),
    )
  }
}
