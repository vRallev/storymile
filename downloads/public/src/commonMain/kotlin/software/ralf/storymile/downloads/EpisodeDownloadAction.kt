package software.ralf.storymile.downloads

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
  /** Starts, cancels or retries the request, or opens the Plus offer. Null disables the control. */
  val onClick: (() -> Unit)?,
  /** True when starting or retrying the download requires an upgrade. */
  val requiresPlus: Boolean = false,
)

/** Observes this episode's control and offers Plus for locked downloads on supported platforms. */
@Composable
fun DownloadRepository.rememberEpisodeDownloadAction(
  episode: EpisodeSnapshot,
  gate: DownloadGate,
): EpisodeDownloadAction? {
  // Replace the action immediately when playback advances and cancel the previous observation.
  val action =
    key(this, episode, gate) {
      val scope = rememberCoroutineScope()
      remember(scope) { episodeDownloadAction(episode = episode, gate = gate, scope = scope) }
        .collectAsState()
        .value
    }
  // Keep the current navigation callback independent of the transfer observation.
  return if (action?.requiresPlus == true) {
    action.copy(onClick = LocalOpenDownloadUpsell.current)
  } else {
    action
  }
}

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
      val row = request.download
      val canStartOrRetry =
        when (val status = row?.status) {
          null,
          is Status.Failed -> true
          is Status.Retrying -> status.canRetryNow
          is Status.Waiting,
          is Status.Downloading -> {
            // Users can cancel pending transfers even after losing access.
            return@mapStateFlow EpisodeDownloadAction(status = status, onClick = { cancel(row.id) })
          }
          is Status.Complete -> false
        }
      val ready = canStartOrRetry && !request.loading
      val click: (() -> Unit)? =
        when {
          !ready || request.access != Access.ENABLED -> null
          row == null -> {
            { download(episode) }
          }
          else -> {
            { retry(row.id) }
          }
        }
      EpisodeDownloadAction(
        status = row?.status,
        onClick = click,
        requiresPlus = ready && request.access == Access.LOCKED,
      )
    }
}

/** Keep the request ID with its status so an old click cannot cancel a replacement transfer. */
private data class Request(
  val download: DownloadRepository.Download?,
  val access: Access,
  val loading: Boolean,
)
