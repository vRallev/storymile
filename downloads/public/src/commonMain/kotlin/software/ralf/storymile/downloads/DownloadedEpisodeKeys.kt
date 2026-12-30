package software.ralf.storymile.downloads

import kotlinx.coroutines.flow.StateFlow
import software.ralf.storymile.downloads.DownloadRepository.State
import software.ralf.storymile.downloads.DownloadRepository.Status
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.util.mapStateFlow

/** Emits the keys of completed downloads. Transfer progress alone does not change the set. */
fun DownloadRepository.downloadedEpisodeKeys(): StateFlow<Set<EpisodeKey>> {
  // mapStateFlow serializes the mapper. Keep only the keys, never a second list of episodes.
  var keys = emptySet<EpisodeKey>()
  return state.mapStateFlow { current ->
    if (current.matchesCompletedKeys(keys)) {
      return@mapStateFlow keys
    }
    keys = buildSet {
      for (request in current.downloads) {
        if (request.status is Status.Complete) {
          add(request.episode.episodeKey)
        }
      }
    }
    keys
  }
}

/** Progress updates preserve insertion order. A reorder can safely rebuild the set. */
private fun State.matchesCompletedKeys(keys: Set<EpisodeKey>): Boolean {
  val previous = keys.iterator()
  for (request in downloads) {
    if (request.status !is Status.Complete) {
      continue
    }
    if (!previous.hasNext() || previous.next() != request.episode.episodeKey) {
      return false
    }
  }
  return !previous.hasNext()
}
