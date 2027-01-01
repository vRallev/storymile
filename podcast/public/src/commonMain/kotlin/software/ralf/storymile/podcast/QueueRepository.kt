package software.ralf.storymile.podcast

import kotlinx.coroutines.flow.StateFlow

/**
 * Stores the current user's episode queue. Writes return immediately and run in submission order
 * while the user scope is active. Observe [episodes] for saved changes. Failed writes are logged.
 */
interface QueueRepository {
  /**
   * Episodes in queue order. The first collector starts loading. The value is null until a read
   * succeeds and empty when the queue is empty. Failed reads keep the last value and retry.
   */
  val episodes: StateFlow<List<EpisodeSnapshot>?>

  /**
   * Adds [episode] at the end, or at the start when [atFront] is true. An existing entry keeps its
   * position. Observe [episodes] for the updated queue.
   */
  fun save(episode: EpisodeSnapshot, atFront: Boolean = false)

  /**
   * Inserts or moves [episode] immediately after [current] without starting playback. Pass null for
   * an empty queue. Ignore the request if [current] left the queue or is [episode] itself.
   */
  fun playNext(episode: EpisodeSnapshot, current: EpisodeSnapshot?)

  /** Removes [episode] and its download if queued. Playback completion keeps manual downloads. */
  fun remove(episode: EpisodeSnapshot, reason: RemovalReason = RemovalReason.EXPLICIT)

  /**
   * Removes [episode] and its download if queued. After removal, calls [onRemoved] on the writer's
   * coroutine with an action that restores the previous sort position if it is free, or appends
   * otherwise. Undo does nothing if the episode is already queued again.
   */
  fun removeWithUndo(episode: EpisodeSnapshot, onRemoved: (undo: () -> Unit) -> Unit)

  /**
   * Moves [episode] to the current index of [target]. Matches entries by feed URL and episode ID.
   * Does nothing if either entry is missing.
   */
  fun move(episode: EpisodeSnapshot, target: EpisodeSnapshot)

  /** Determines which downloads to release when an episode leaves the queue. */
  enum class RemovalReason {
    /** The listener removed the entry and its copy. */
    EXPLICIT,
    /** Playback ended. Only the automatic copy belongs to the queue. */
    PLAYBACK_FINISHED,
  }
}
