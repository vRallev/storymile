package software.ralf.storymile.player

import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineStart
import software.ralf.app.platform.inject.metro.ContributesScoped
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.Scoped
import software.ralf.app.platform.scope.coroutine.launch
import software.ralf.storymile.podcast.EpisodeHistoryRepository
import software.ralf.storymile.podcast.LocalEpisodeId
import software.ralf.storymile.user.UserScope

/** Records each episode once per listening session, including when an episode resumes. */
@SingleIn(UserScope::class)
@ContributesScoped(UserScope::class)
class EpisodeHistoryRecorder(
  private val player: Player,
  private val history: EpisodeHistoryRepository,
) : Scoped {
  override fun onEnterScope(scope: Scope) {
    scope.launch(start = CoroutineStart.UNDISPATCHED) {
      var recordedEpisodeId: LocalEpisodeId? = null
      player.updates.collect { state ->
        val id = state.localEpisodeId
        // A pause request starts a new session only after the transport actually stops.
        if ((!state.playWhenReady && !state.isPlaying) || id != recordedEpisodeId) {
          recordedEpisodeId = null
        }
        // Buffering, seeks, and automatic source retries keep the same play intent.
        if (
          state.playWhenReady &&
            state.isPlaying &&
            state.error == null &&
            state.requestedSeekPositionMillis == null &&
            id != null &&
            id != recordedEpisodeId
        ) {
          val episode = state.episode ?: return@collect
          recordedEpisodeId = id
          history.record(episode = episode, episodeId = id)
        }
      }
    }
  }
}
