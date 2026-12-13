package software.ralf.storymile.player

import dev.zacsweers.metro.SingleIn
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import software.ralf.app.platform.inject.metro.ContributesScoped
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.Scoped
import software.ralf.app.platform.scope.coroutine.launch
import software.ralf.storymile.podcast.LocalEpisodeId
import software.ralf.storymile.user.UserScope

/** Rewinds once on a cold start or after at least five minutes away from an episode. */
@SingleIn(UserScope::class)
@ContributesScoped(UserScope::class)
class ResumeRewind(
  private val player: Player,
  private val playbackPreferences: PlaybackPreferences,
  private val clock: Clock,
) : Scoped {
  private val rewindAfter = mutableMapOf<LocalEpisodeId, Instant>()

  override fun onEnterScope(scope: Scope) {
    scope.launch(InlineDispatcher) {
      var previous = Player.State()
      player.state.collect { current ->
        onPlayerUpdate(previous = previous, current = current)
        previous = current
      }
    }
  }

  private fun onPlayerUpdate(previous: Player.State, current: Player.State) {
    if (current.error != null || current.isComplete) {
      return
    }
    // Play intent survives buffering, seeks and automatic source retries.
    val switched = previous.localEpisodeId != current.localEpisodeId
    if (!switched && previous.playWhenReady == current.playWhenReady) {
      return
    }
    if (previous.playWhenReady) {
      previous.localEpisodeId?.let { pause(it) }
    }
    // Reopening failed audio continues the same playback attempt.
    if (current.playWhenReady && (switched || previous.error == null)) {
      rewind(current)
    }
  }

  private fun pause(id: LocalEpisodeId) {
    // Wall time includes device sleep.
    val now = clock.now()
    rewindAfter.values.removeAll { it <= now }
    rewindAfter[id] = now + 5.minutes
  }

  private fun rewind(state: Player.State) {
    val id = state.localEpisodeId ?: return
    val deadline = rewindAfter.remove(id)
    if ((deadline != null && clock.now() < deadline) || !state.isPositionConfirmed) {
      return
    }
    val rewind = playbackPreferences.state.value.rewindOnResumeSeconds.seconds
    if (rewind.isPositive() && state.positionMillis > 0) {
      player.seekTo((state.positionMillis - rewind.inWholeMilliseconds).coerceAtLeast(0L))
    }
  }

  // Seek before the player loads the source. Dispatchers.Unconfined can defer collection until
  // after playback starts when the caller is already in an unconfined event loop.
  private object InlineDispatcher : CoroutineDispatcher() {
    override fun dispatch(context: CoroutineContext, block: Runnable) = block.run()
  }
}
