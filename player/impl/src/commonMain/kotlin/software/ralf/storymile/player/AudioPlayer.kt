package software.ralf.storymile.player

import kotlinx.coroutines.flow.StateFlow

/** Platform audio transport. Commands run on the main dispatcher; close releases all resources. */
abstract class AudioPlayer {
  abstract val state: StateFlow<State>

  /** Preserves a user gesture when playback must wait for the episode's queue entry. */
  open fun prepareForPlayback() {}

  /** Replaces the source, resets position, and prepares it without starting playback. */
  abstract fun load(source: String)

  /** Loads a network enclosure with the given stable episode identity. */
  open fun loadEpisode(source: String, cacheKey: String) {
    load(source)
  }

  /** Stops playback, releases the current source, and resets [state]. */
  abstract fun clear()

  /** Starts playback, including when the current source is still preparing. */
  abstract fun play()

  abstract fun pause()

  /** Repositions the source and reports [requestId] when the new position is available. */
  abstract fun seekTo(positionMillis: Long, requestId: Int = 0)

  /** Changes speed while preserving pitch. The speed survives source changes. */
  abstract fun setSpeed(speed: Float)

  abstract fun close()

  data class State(
    val source: String? = null,
    val positionMillis: Long = 0,
    val durationMillis: Long = 0,
    val isPlaying: Boolean = false,
    val playWhenReady: Boolean = false,
    val isReady: Boolean = false,
    val hasEnded: Boolean = false,
    val error: String? = null,
    val isPlaybackSuppressed: Boolean = false,
    /** Reopen the episode when its cached version cannot be continued. */
    val requiresFreshSource: Boolean = false,
    val appliedSeekRequestId: Int = 0,
    /** Furthest media position verified from audio frames, if the transport reports it. */
    val decodedThroughMillis: Long? = null,
    /** Provisional media duration for display until the transport reports [durationMillis]. */
    val estimatedDurationMillis: Long? = null,
  )
}
