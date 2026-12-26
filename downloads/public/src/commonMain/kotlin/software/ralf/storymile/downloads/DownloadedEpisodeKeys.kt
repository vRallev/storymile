package software.ralf.storymile.downloads

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.structuralEqualityPolicy
import software.ralf.storymile.downloads.DownloadRepository.Status
import software.ralf.storymile.podcast.EpisodeKey

/** Observe available audio without rebuilding the library and queue on every progress update. */
@Composable
fun DownloadRepository.downloadedEpisodeKeys(): Set<EpisodeKey> {
  val snapshot = state.collectAsState()
  return remember(snapshot) {
      derivedStateOf(structuralEqualityPolicy()) {
        buildSet {
          for (request in snapshot.value.downloads) {
            if (request.status is Status.Complete) {
              add(request.episode.episodeKey)
            }
          }
        }
      }
    }
    .value
}
