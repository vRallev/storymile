package software.ralf.storymile.podcast

/**
 * Playback queue. [save] appends. Undo restores the previous position if free or appends otherwise.
 */
interface QueueRepository : EpisodeListRepository {
  /** Adds [episode] at the front for immediate playback. Existing entries keep their position. */
  fun addFirst(episode: EpisodeSnapshot)

  /**
   * Moves [episode] to the current index of [target]. Matches entries by feed URL and episode ID.
   * Does nothing if either entry is missing.
   */
  fun move(episode: EpisodeSnapshot, target: EpisodeSnapshot)
}
