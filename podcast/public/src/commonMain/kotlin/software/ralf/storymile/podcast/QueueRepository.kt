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
  val episodes: StateFlow<List<QueuedEpisode>?>

  /**
   * Adds [episode] at the end, or at the start when [atFront] is true. An existing entry keeps its
   * position. Calls [onComplete] on the writer's coroutine with the result of the write.
   */
  fun save(
    episode: QueuedEpisode,
    atFront: Boolean = false,
    onComplete: (saved: Boolean) -> Unit = {},
  )

  /** Removes [episode] if its feed URL and episode ID are queued. */
  fun remove(episode: QueuedEpisode)

  /**
   * Removes [episode] if queued. After a successful removal, calls [onRemoved] on the writer's
   * coroutine with an action that restores the previous sort position if it is free, or appends
   * otherwise. Undo does nothing if the episode is already queued again.
   */
  fun removeWithUndo(episode: QueuedEpisode, onRemoved: (undo: () -> Unit) -> Unit)

  /**
   * Moves [episode] to the current index of [target]. Matches entries by feed URL and episode ID.
   * Does nothing if either entry is missing.
   */
  fun move(episode: QueuedEpisode, target: QueuedEpisode)
}
