package software.ralf.storymile.mediacontrols

import software.ralf.storymile.player.Player

/** A restored queue or a prefetched episode must not create system controls. */
internal val Player.State.requestsPlayback: Boolean
  get() = episode != null && error == null && !isComplete && (playWhenReady || isPlaying)

/** Keep a paused card only for an episode that played in this session. */
internal class PlaybackSession(initial: Player.State) {
  private var previous = initial

  fun accepts(state: Player.State): Boolean {
    val episode = state.episode ?: return false
    if (state.isComplete || state.error != null) {
      return false
    }
    val last = previous
    val sameEpisode =
      if (state.localEpisodeId != null) {
        state.localEpisodeId == last.localEpisodeId
      } else {
        episode.episodeKey == last.episode?.episodeKey
      }
    if (!state.requestsPlayback && !sameEpisode) {
      return false
    }
    previous = state
    return true
  }
}
