package software.ralf.storymile.podcast

import kotlinx.coroutines.flow.StateFlow

/**
 * Stores one of the user's episode lists. Writes run in order while the user scope is active.
 * Observe [episodes] for changes. Failed writes are logged.
 */
interface EpisodeListRepository {
  /**
   * Episodes in display order. The first collector starts loading. Null until the first successful
   * read. Failed reads keep the previous value and retry.
   */
  val episodes: StateFlow<List<EpisodeSnapshot>?>

  /** Adds [episode] in this list's default position. Existing entries keep their position. */
  fun save(episode: EpisodeSnapshot)

  /**
   * Removes the entry with the same feed URL and episode ID. On success, the writer calls
   * [onRemoved] with an action that restores the entry unless it has already been added again.
   */
  fun remove(episode: EpisodeSnapshot, onRemoved: (undo: () -> Unit) -> Unit = {})
}
