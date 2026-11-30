package software.ralf.storymile.player

import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import software.ralf.storymile.player.PlaybackProgressObserver.Cause
import software.ralf.storymile.podcast.EpisodeProgress
import software.ralf.storymile.podcast.LocalEpisodeId
import software.ralf.storymile.podcast.QueuedEpisode
import software.ralf.storymile.user.UserScope

/** Publishes confirmed playback positions for this profile. */
@Inject
@SingleIn(UserScope::class)
class PlaybackUpdates(private val progressObservers: Set<PlaybackProgressObserver>) {
  private var selectedEpisodeId: LocalEpisodeId? = null
  private var lastUpdate: PositionUpdate? = null

  /** Opens a selection and returns the source position to request from the transport. */
  internal fun select(checkpoint: EpisodeProgress?): Duration {
    // A retry of the current row can precede a queue refresh or a database write.
    val resume =
      lastUpdate?.progress?.takeIf { it.episodeId == checkpoint?.episodeId } ?: checkpoint
    selectedEpisodeId = resume?.episodeId
    lastUpdate = null
    progressObservers.forEach { it.onSelection(resume) }
    return resume?.takeUnless { it.isCompleted }?.position ?: Duration.ZERO
  }

  /** Publishes a confirmed sample, or the last confirmed position at a playback boundary. */
  internal fun positionChanged(episode: QueuedEpisode, positionMillis: Long?, cause: Cause) {
    val id = selectedEpisodeId ?: return
    val progress =
      if (
        positionMillis != null &&
          (positionMillis > 0 || cause == Cause.Seek || cause == Cause.Completion)
      ) {
        EpisodeProgress(
          episodeId = id,
          position = positionMillis.coerceAtLeast(0).milliseconds,
          isCompleted = cause == Cause.Completion,
        )
      } else {
        // A preparing or failed source can lack a usable position.
        lastUpdate?.progress ?: return
      }
    val update = PositionUpdate(progress = progress, cause = cause)
    if (lastUpdate == update) {
      return
    }
    lastUpdate = update
    // Complete delivery before a rapid switch can read the outgoing episode's checkpoint.
    progressObservers.forEach {
      it.onPosition(episode = episode, progress = progress, cause = cause)
    }
  }

  private data class PositionUpdate(val progress: EpisodeProgress, val cause: Cause)
}
