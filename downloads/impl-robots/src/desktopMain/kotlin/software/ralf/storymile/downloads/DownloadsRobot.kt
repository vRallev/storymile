package software.ralf.storymile.downloads

import software.ralf.app.platform.inject.robot.ContributesRobot
import software.ralf.app.platform.robot.Robot
import software.ralf.storymile.downloads.DownloadRepository.Status
import software.ralf.storymile.podcast.FakePodcasts
import software.ralf.storymile.user.UserScope

/** Controls transfers without changing the profile's download access. */
@ContributesRobot(UserScope::class)
class DownloadsRobot(private val downloads: TestDownloadRepository) : Robot {
  /** Simulates completed downloads retained from an earlier session. */
  fun addSamples(count: Int = 3) {
    FakePodcasts.queue.take(count).asReversed().forEach { downloads.download(it) }
    completePending()
  }

  /** Shows a transfer with a known size beside a failure that the user can retry. */
  fun addTransfers() {
    val current = downloads.state.value
    val transfers =
      listOf(
          Status.Downloading(bytes = 14_800_000L, total = 36_500_000L),
          Status.Failed(DownloadFailure.INSUFFICIENT_STORAGE),
        )
        .mapIndexed { index, status ->
          DownloadRepository.Download(
            id = 100L + index,
            episode = FakePodcasts.queue[index + 3],
            automatic = false,
            status = status,
          )
        }
    downloads.setState(current.copy(downloads = transfers + current.downloads))
  }

  /** Advance the most recent request without a network connection. */
  fun advance(bytes: Long, total: Long? = 36_500_000L) {
    val current = downloads.state.value
    val latest = current.downloads.first()
    val updated = latest.copy(status = Status.Downloading(bytes = bytes, total = total))
    downloads.setState(current.copy(downloads = listOf(updated) + current.downloads.drop(1)))
  }

  /** Completes current requests so the UI can react to the saved files. */
  fun completePending() {
    val current = downloads.state.value
    downloads.setState(
      current.copy(
        downloads =
          current.downloads.map {
            if (it.status == Status.Pending || it.status is Status.Downloading) {
              it.copy(status = Status.Complete(byteCount = 36_500_000L, contentType = "audio/mpeg"))
            } else {
              it
            }
          },
      ),
    )
  }
}
