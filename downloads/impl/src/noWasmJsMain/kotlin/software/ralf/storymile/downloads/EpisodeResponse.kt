package software.ralf.storymile.downloads

import software.ralf.storymile.downloads.EpisodeTransfer.Result.Complete
import software.ralf.storymile.downloads.EpisodeTransfer.Result.Failed

/** Validates both streamed responses and files delivered by the system download service. */
internal class EpisodeResponse(
  status: Int,
  resume: EpisodeDownloadFiles.Resume? = null,
  assembledSize: Long? = null,
  header: (String) -> String?,
) {
  private val type = header("Content-Type")?.substringBefore(';')?.trim()?.lowercase()
  private val declared = header("Content-Length")?.trim()
  private val range = header("Content-Range")
  val etag = header("ETag")
  val offset = if (status == 206 && resume != null) resume.offset else 0L
  // Content-Length on a 206 describes only the remaining bytes.
  val total =
    if (status == 206) {
      range?.substringAfterLast('/')?.toLongOrNull()
    } else {
      declared?.toLongOrNull()
    }

  val failure =
    when {
      status == 408 || status == 429 || status in 500..599 ->
        Failed(reason = DownloadFailure.NETWORK, retryAfter = header("Retry-After"))
      type.isDocument() -> Failed(DownloadFailure.INVALID_RESPONSE)
      status == 206 && resume != null && matches(resume) -> null
      // URLSession owns both parts and can deliver a complete file with the last range headers.
      status == 206 && assembledSize != null && assembledSize == total && hasFinalRange() -> null
      status != 200 || range != null -> Failed(DownloadFailure.INVALID_RESPONSE)
      declared != null && (total == null || total <= 0) -> Failed(DownloadFailure.INVALID_RESPONSE)
      else -> null
    }

  /** Retry an unusable range once without a range request. */
  val restart = resume != null && (status == 416 || (status == 206 && failure != null))

  // The same URL can serve different ad inserts. Only append the exact suffix of this recording.
  private fun matches(resume: EpisodeDownloadFiles.Resume): Boolean {
    return etag == resume.etag &&
      (resume.total == null || resume.total == total) &&
      hasFinalRange(resume.offset)
  }

  private fun hasFinalRange(expectedStart: Long? = null): Boolean {
    val size = total ?: return false
    val start = range?.substringBefore('-')?.substringAfter(' ')?.toLongOrNull() ?: return false
    return start in 1 until size &&
      (expectedStart == null || start == expectedStart) &&
      range.equals("bytes $start-${size - 1}/$size", ignoreCase = true) &&
      (declared == null || declared.toLongOrNull() == size - start)
  }

  /** A partial response can be retried. An oversized one contradicts the response headers. */
  fun finish(written: Long): EpisodeTransfer.Result =
    when {
      failure != null -> failure
      total != null && written < total -> Failed(DownloadFailure.NETWORK)
      written <= 0 || (total != null && written > total) -> Failed(DownloadFailure.INVALID_RESPONSE)
      else -> Complete(written, type)
    }

  private fun String?.isDocument(): Boolean =
    this != null &&
      (startsWith("text/") ||
        endsWith("mpegurl") ||
        this == "application/json" ||
        this == "application/xhtml+xml" ||
        this == "application/dash+xml")
}
