package software.ralf.storymile.player

import dev.zacsweers.metro.Inject
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import software.ralf.storymile.podcast.LocalEpisodeId

/**
 * Tracks recent pauses per episode for one player lifetime. A cold start has no recent pauses.
 *
 * Use wall time so pauses include device sleep.
 */
@Inject
class ResumeRewind(private val clock: Clock) {
  private val pauses = mutableMapOf<LocalEpisodeId, Pause>()

  /** Start the rewind timer when playback pauses. */
  fun pause(id: LocalEpisodeId?) {
    if (id == null) {
      return
    }
    val now = clock.now()
    pauses.values.removeAll { it.rewindAfter <= now }
    pauses[id] = Pause(rewindAfter = now + 5.minutes)
  }

  /** A second Play can switch back before the recorder saves the outgoing position. */
  fun switchFrom(state: Player.State) {
    val id = state.localEpisodeId ?: return
    // Keep the original deadline if playback was already paused.
    if (state.playWhenReady) {
      pause(id)
    }
    if (state.isPositionConfirmed && state.error == null && (state.isPlaying || state.isReady)) {
      pauses[id]?.positionMillis = if (state.inCompletionWindow) 0L else state.positionMillis
    }
  }

  /** Use the outgoing position only for an immediate return to a previously loaded source. */
  fun switchedPositionMillis(id: LocalEpisodeId): Long? =
    pauses[id]?.takeIf { clock.now() < it.rewindAfter }?.positionMillis

  /** Consume the pause once. Never replace an outstanding seek with an automatic one. */
  fun positionMillis(state: Player.State, rewindSeconds: Int): Long {
    val id = state.localEpisodeId ?: return state.positionMillis
    val pause = pauses.remove(id)
    if ((pause != null && clock.now() < pause.rewindAfter) || !state.isPositionConfirmed) {
      return state.positionMillis
    }
    return (state.positionMillis - rewindSeconds.seconds.inWholeMilliseconds).coerceAtLeast(0L)
  }

  private class Pause(val rewindAfter: Instant, var positionMillis: Long? = null)
}
