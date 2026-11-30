package software.ralf.storymile.player

import software.ralf.storymile.podcast.EpisodeProgress
import software.ralf.storymile.podcast.QueuedEpisode

/** Receives confirmed playback progress synchronously, in selection order. */
interface PlaybackProgressObserver {
  /** Opens a selection at its resume checkpoint, or clears it when the queue is empty. */
  fun onSelection(progress: EpisodeProgress?)

  /**
   * Receives changes to the confirmed position or its cause. The outgoing episode's final update
   * precedes the next selection.
   */
  fun onPosition(episode: QueuedEpisode, progress: EpisodeProgress, cause: Cause)

  /** Identifies the transport update that supplied a position. */
  enum class Cause {
    Playback,
    Seek,
    Pause,
    Completion,
    Interruption,
  }
}
