package software.ralf.storymile.downloads

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import software.ralf.storymile.downloads.DownloadGate.Access
import software.ralf.storymile.downloads.DownloadRepository.State
import software.ralf.storymile.downloads.DownloadRepository.Status
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.util.mapStateFlow

/** Manual download control shared by episode details and the player. */
data class EpisodeDownloadAction(
  /** Current request, or null when this episode has no download. */
  val status: Status?,
  /** True when the request cannot start on the current connection. */
  val waitingForWifi: Boolean,
  /** Starts, cancels or retries the request. Null when no transfer action is available. */
  val onClick: (() -> Unit)?,
)

/**
 * Observes the manual download action for [episode] and [gate] for the lifetime of [scope]. The
 * action is null on unsupported platforms. Manage completed files in Downloads or Settings.
 */
fun DownloadRepository.episodeDownloadAction(
  episode: EpisodeSnapshot,
  gate: DownloadGate,
  scope: CoroutineScope,
): StateFlow<EpisodeDownloadAction?> {
  fun request(current: State, access: Access): Request {
    val row = current.downloads.find { it.episode.episodeKey == episode.episodeKey }
    return Request(
      download = row,
      access = access,
      loading = current.isLoading,
      waitingForWifi = current.waitingForWifi && row?.status is Status.Waiting,
    )
  }

  // Conflate changes to other episodes before creating new click handlers.
  return combine(state, gate.access) { current, access -> request(current, access) }
    .stateIn(
      scope = scope,
      started = SharingStarted.Eagerly,
      initialValue = request(state.value, gate.access.value),
    )
    .mapStateFlow { request ->
      if (request.access == Access.UNAVAILABLE) {
        return@mapStateFlow null
      }
      val allowed = request.access == Access.ENABLED && !request.loading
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
          is Status.Waiting,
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
  val access: Access,
  val loading: Boolean,
  val waitingForWifi: Boolean,
)
