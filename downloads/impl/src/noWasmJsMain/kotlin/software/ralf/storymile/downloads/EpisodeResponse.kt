package software.ralf.storymile.downloads

import software.ralf.storymile.downloads.EpisodeTransfer.Result.Complete
import software.ralf.storymile.downloads.EpisodeTransfer.Result.Failed

/** Validates both streamed responses and files delivered by the system download service. */
internal class EpisodeResponse(status: Int, header: (String) -> String?) {
  private val type = header("Content-Type")?.substringBefore(';')?.trim()?.lowercase()
  private val declared = header("Content-Length")?.trim()
  val total = declared?.toLongOrNull()

  // Clients follow redirects. Reject partial responses and error pages returned as 200.
  val failure =
    when {
      status == 408 || status == 429 || status in 500..599 ->
        Failed(reason = DownloadFailure.NETWORK, retryAfter = header("Retry-After"))
      status != 200 || header("Content-Range") != null || type.isDocument() ->
        Failed(DownloadFailure.INVALID_RESPONSE)
      declared != null && (total == null || total <= 0) -> Failed(DownloadFailure.INVALID_RESPONSE)
      else -> null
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
