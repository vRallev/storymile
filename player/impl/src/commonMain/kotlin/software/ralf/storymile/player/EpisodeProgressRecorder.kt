package software.ralf.storymile.player

import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import software.ralf.storymile.player.PlaybackProgressObserver.Cause
import software.ralf.storymile.podcast.EpisodeProgress
import software.ralf.storymile.podcast.EpisodeProgressRepository
import software.ralf.storymile.podcast.QueuedEpisode
import software.ralf.storymile.user.UserScope

/** Checkpoints confirmed transport positions for the selected queue entry. */
@Inject
@ContributesIntoSet(UserScope::class)
class EpisodeProgressRecorder(private val repository: EpisodeProgressRepository) :
  PlaybackProgressObserver {
  private var saved: EpisodeProgress? = null

  override fun onSelection(progress: EpisodeProgress?) {
    saved = progress
  }

  override fun onPosition(episode: QueuedEpisode, progress: EpisodeProgress, cause: Cause) {
    val previous = saved ?: return
    if (previous == progress) {
      return
    }
    // Completed episodes replay from zero even if their final checkpoint was at the end.
    val lastPosition = if (previous.isCompleted) Duration.ZERO else previous.position
    if (cause == Cause.Playback && progress.position - lastPosition < 5.seconds) {
      return
    }
    repository.saveProgress(episode = episode, progress = progress)
    saved = progress
  }
}
