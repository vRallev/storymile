package software.ralf.storymile.player

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import software.ralf.storymile.podcast.EpisodeProgress
import software.ralf.storymile.podcast.EpisodeProgressRepository
import software.ralf.storymile.podcast.QueuedEpisode
import software.ralf.storymile.podcast.progress

/** Checkpoints confirmed transport positions for the selected queue entry. */
internal class EpisodeProgressRecorder(private val repository: EpisodeProgressRepository) {
  private var saved: EpisodeProgress? = null
  private var confirmed: EpisodeProgress? = null

  /**
   * Starts tracking [entry] and returns its resume position. Completed episodes replay from zero.
   */
  fun select(entry: QueueEntry?): Duration {
    saved = entry?.let { selected ->
      // A retry can reach the player before its last checkpoint reaches the queue collector.
      confirmed?.takeIf { it.episodeId == selected.episodeId }
        ?: repository.progress(selected.episode)?.takeIf { it.episodeId == selected.episodeId }
        ?: selected.progress
    }
    confirmed = null
    return saved?.takeUnless { it.isCompleted }?.position ?: Duration.ZERO
  }

  /** Receives positions for the current source after the transport has applied any pending seek. */
  fun onPosition(episode: QueuedEpisode, audio: AudioPlayer.State, userSeekApplied: Boolean) {
    val previous = saved ?: return
    val position = audio.positionMillis.coerceAtLeast(0).milliseconds
    val finishedOrSought = audio.hasEnded || userSeekApplied
    if (finishedOrSought || position > Duration.ZERO) {
      confirmed = previous.copy(position = position, isCompleted = audio.hasEnded)
    }
    val lastPosition = if (previous.isCompleted) Duration.ZERO else previous.position
    if (
      finishedOrSought ||
        (!audio.isPlaying && !audio.playWhenReady) ||
        position - lastPosition >= 5.seconds
    ) {
      flush(episode)
    }
  }

  /** Submits any remaining confirmed progress before playback pauses, fails, or changes source. */
  fun flush(episode: QueuedEpisode) {
    val progress = confirmed ?: return
    if (progress != saved) {
      repository.saveProgress(episode = episode, progress = progress)
      saved = progress
    }
  }
}
