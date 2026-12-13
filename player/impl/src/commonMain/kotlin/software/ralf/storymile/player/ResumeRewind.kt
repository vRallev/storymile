package software.ralf.storymile.player

import dev.zacsweers.metro.Inject
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import software.ralf.storymile.podcast.LocalEpisodeId

/** Tracks recent pauses per episode for one player lifetime. A cold start has no recent pauses. */
class ResumeRewind internal constructor(private val clock: Clock) {
  private val rewindAfter = mutableMapOf<LocalEpisodeId, Instant>()

  // Use wall time to include sleep while the player is in the background.
  @Inject constructor() : this(Clock.System)

  /** Switching episodes starts a pause for the outgoing episode. */
  fun pause(id: LocalEpisodeId?) {
    if (id == null) {
      return
    }
    val now = clock.now()
    rewindAfter.values.removeAll { it <= now }
    rewindAfter[id] = now + 5.minutes
  }

  /** Consume the pause once. Never replace an outstanding seek with an automatic one. */
  fun positionMillis(state: Player.State, rewindSeconds: Int): Long {
    val id = state.localEpisodeId ?: return state.positionMillis
    val deadline = rewindAfter.remove(id)
    if ((deadline != null && clock.now() < deadline) || !state.isPositionConfirmed) {
      return state.positionMillis
    }
    return (state.positionMillis - rewindSeconds.seconds.inWholeMilliseconds).coerceAtLeast(0L)
  }
}
