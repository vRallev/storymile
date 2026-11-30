package software.ralf.storymile.player

import software.ralf.storymile.podcast.EpisodeProgress
import software.ralf.storymile.podcast.LocalEpisodeId
import software.ralf.storymile.podcast.QueuedEpisode

/** A queued episode and its profile-local resume checkpoint. */
internal data class QueueEntry(val episode: QueuedEpisode, val progress: EpisodeProgress) {
  val episodeId: LocalEpisodeId
    get() = progress.episodeId

  /** Checkpoint updates alone leave the queue selection in place. */
  fun sameEpisode(other: QueueEntry): Boolean =
    episodeId == other.episodeId && episode == other.episode
}
