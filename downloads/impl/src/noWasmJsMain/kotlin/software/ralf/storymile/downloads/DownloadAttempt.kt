package software.ralf.storymile.downloads

import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import software.ralf.storymile.downloads.DownloadRepository.Status

/** Progress and policy pauses change the status without resetting the retry budget. */
internal class DownloadAttempt(
  var status: Status = Status.Pending,
  private val retryCount: Int = 0,
  var retry: Status.Retrying? = null,
) {
  /** Minimum free space for the next attempt, once the server has reported the file size. */
  var requiredBytes = 1L

  /** Only network failures are retried. The schedule lives for this profile session. */
  fun networkFailure(header: String?, now: Instant): DownloadAttempt {
    val server = retryAfter(header, now)
    if (retryCount >= 5) {
      return DownloadAttempt(
        status = Status.Failed(DownloadFailure.NETWORK),
        retry = server?.let { Status.Retrying(at = it, canRetryNow = false) },
      )
    }
    val interval = (5 shl retryCount).seconds
    val jitter = Random.nextLong(interval.inWholeMilliseconds / 5).milliseconds
    return DownloadAttempt(
      retryCount = retryCount + 1,
      retry =
        Status.Retrying(
          at = maxOf(now + interval, server ?: now) + jitter,
          canRetryNow = server == null,
        ),
    )
  }
}
