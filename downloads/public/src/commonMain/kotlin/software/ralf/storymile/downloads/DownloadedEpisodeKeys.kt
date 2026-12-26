package software.ralf.storymile.downloads

import kotlinx.coroutines.flow.StateFlow
import software.ralf.storymile.downloads.DownloadRepository.Status
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.util.mapStateFlow

/** Emits the keys of completed downloads. Transfer progress alone does not change the set. */
fun DownloadRepository.downloadedEpisodeKeys(): StateFlow<Set<EpisodeKey>> =
  state.mapStateFlow { current ->
    buildSet {
      for (request in current.downloads) {
        if (request.status is Status.Complete) {
          add(request.episode.episodeKey)
        }
      }
    }
  }
