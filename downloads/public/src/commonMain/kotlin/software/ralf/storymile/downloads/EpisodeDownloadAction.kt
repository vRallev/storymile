package software.ralf.storymile.downloads

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.structuralEqualityPolicy
import software.ralf.storymile.downloads.DownloadRepository.Status
import software.ralf.storymile.podcast.EpisodeSnapshot

/** Manual download control shared by episode details and the player. */
data class EpisodeDownloadAction(
  /** Current request, or null when this episode has no download. */
  val status: Status?,
  /** True when the request cannot start on the current connection. */
  val waitingForWifi: Boolean,
  /** Starts, cancels or retries the request. Null disables the button. */
  val onClick: (() -> Unit)?,
)

/**
 * Returns null on unsupported platforms. Completed files are managed from Downloads or Settings.
 */
@Composable
fun DownloadRepository.episodeDownloadAction(
  episode: EpisodeSnapshot,
  gate: DownloadGate,
): EpisodeDownloadAction? {
  val access by gate.access.collectAsState()
  if (access == DownloadGate.Access.UNAVAILABLE) {
    return null
  }
  val snapshot = state.collectAsState()
  // Transfer progress for other episodes must not invalidate the current details or player.
  val request by
    remember(snapshot, episode.episodeKey) {
      derivedStateOf(structuralEqualityPolicy()) {
        val current = snapshot.value
        val row = current.downloads.find { it.episode.episodeKey == episode.episodeKey }
        Request(
          download = row,
          loading = current.isLoading,
          waitingForWifi = current.waitingForWifi && row?.status == Status.Pending,
        )
      }
    }
  return remember(this, episode, access, request) {
    val allowed = access == DownloadGate.Access.ENABLED && !request.loading
    val row = request.download
    val click: (() -> Unit)? =
      when (row?.status) {
        null ->
          if (allowed) {
            { download(episode) }
          } else null
        is Status.Failed ->
          if (allowed) {
            { retry(row.id) }
          } else null
        Status.Pending,
        is Status.Downloading -> {
          { cancel(row.id) }
        }
        is Status.Complete -> null
      }
    EpisodeDownloadAction(
      status = row?.status,
      waitingForWifi = request.waitingForWifi,
      onClick = click,
    )
  }
}

/** Keep the request ID with its status so an old click cannot cancel a replacement transfer. */
private data class Request(
  val download: DownloadRepository.Download?,
  val loading: Boolean,
  val waitingForWifi: Boolean,
)
