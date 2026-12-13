package software.ralf.storymile.player

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.LocalEpisodeId

/**
 * Plays the user's Library Queue and records episodes in History when audio starts. When audio
 * ends, removes the episode and selects the next row. Autoplay continues unless
 * [setPauseAtEndOfEpisode] requests a pause. The last row wraps to the first. Resuming after a cold
 * start or at least five minutes paused rewinds by the profile setting. Shorter pauses keep the
 * exact position.
 */
interface Player {
  /**
   * Current selection and audio state. Selecting a paused episode starts caching its network audio.
   * On startup, the player selects the last episode observed playing at its saved position and
   * waits for play. If that episode is absent, it selects the queue head.
   */
  val state: StateFlow<State>

  /**
   * The current snapshot, then every state change in order. Use this to record transitions such as
   * episode completion before auto-advance. Use [state] when only the latest snapshot matters.
   */
  val updates: Flow<State>

  /** Pauses, resumes, or retries failed audio. Does nothing when the queue is empty. */
  fun togglePlayback()

  /** Pauses playback and cancels pending play requests. Does not start or retry audio. */
  fun pause()

  /**
   * If [enabled], finish the selected episode and leave the next one paused. Changing the selection
   * clears this request. Pausing, seeking and resuming the same episode keep it.
   */
  fun setPauseAtEndOfEpisode(enabled: Boolean)

  /**
   * Resumes [episode] or starts from zero if completed. A pending seek on the selected episode
   * takes priority. Adds it to the front if absent. A queued episode keeps its position. Repeated
   * requests leave playback uninterrupted.
   */
  fun play(episode: EpisodeSnapshot)

  /**
   * Seeks in the selected episode, clamping to the duration reported by the audio source. Before
   * loading, the latest request sets the start position without starting playback. During
   * preparation, the latest request applies when the source is ready. A seek in paused audio
   * restarts the five-minute delay before automatic rewind.
   */
  fun seekTo(positionMillis: Long)

  /**
   * Saves a speed for the selected show and applies it immediately, preserving pitch. Rounds to the
   * nearest tenth between 0.5 and 2.0.
   */
  fun setSpeed(speed: Float)

  /** Removes the selected show's override and applies the profile default. */
  fun useDefaultSpeed()

  /** A snapshot shared by all playback controls. */
  data class State(
    /** Current episode title, or null when no episode is selected. */
    val title: String? = null,
    /** Source position in milliseconds, including the saved position before playback starts. */
    val positionMillis: Long = 0,
    /**
     * Source duration, or a media or feed estimate that fits the known audio. Zero means unknown.
     */
    val durationMillis: Long = 0,
    /** Whether the transport is currently producing audio. */
    val isPlaying: Boolean = false,
    /** Effective speed for this episode, including any override for its show. */
    val speed: Float = 1f,
    /** Whether the selected episode ended or playback emptied the queue. */
    val isComplete: Boolean = false,
    /** Whether the current source is ready for seeking. */
    val isReady: Boolean = false,
    /** Playback failure, or null when no failure is present. */
    val error: String? = null,
    /** Selected Library Queue entry, or null if the queue is empty. */
    val episode: EpisodeSnapshot? = null,
    /** Whether audio should play when ready, including while it is preparing. */
    val playWhenReady: Boolean = false,
    /** Whether the system is preventing playback, for example after a loss of audio focus. */
    val isPlaybackSuppressed: Boolean = false,
    /** Requested seek position until the transport reports the position it applied. */
    val requestedSeekPositionMillis: Long? = null,
    /** Latest accepted seek request, including after the transport applies it. */
    val seekRequestId: Int = 0,
    /** Whether the selected show follows changes to the profile default. */
    val useDefaultSpeed: Boolean = true,
    /** Remaining entries in Library Queue order, including the selected episode. */
    val queuedEpisodes: List<EpisodeSnapshot> = emptyList(),
    /** Profile-local ID of the selected queue entry. It survives changes to the feed GUID. */
    val localEpisodeId: LocalEpisodeId? = null,
    /** Furthest known media position for the seek slider when the total duration is unknown. */
    val seekablePositionMillis: Long = 0,
    /** Whether [durationMillis] is a positive estimate that the source can still correct. */
    val isDurationEstimated: Boolean = false,
    /** Seconds to skip in either direction for the active profile. */
    val skipIntervalSeconds: Int = PlaybackPreferences.DEFAULT_SKIP_INTERVAL_SECONDS,
  ) {
    /**
     * Whether playback can resume at [positionMillis] from confirmed media or a saved checkpoint.
     */
    val isPositionConfirmed: Boolean
      get() =
        requestedSeekPositionMillis == null &&
          (positionMillis <= seekablePositionMillis || (durationMillis > 0 && !isDurationEstimated))

    /** Applies the profile's skip interval and the selected show's effective speed. */
    fun withPreferences(preferences: PlaybackPreferences.State): State {
      val showSpeed = episode?.let { preferences.showSpeeds[it.feedUrl] }
      return copy(
        speed = showSpeed ?: preferences.defaultSpeed,
        useDefaultSpeed = showSpeed == null,
        skipIntervalSeconds = preferences.skipIntervalSeconds,
      )
    }
  }
}

/** Episodes in playback order, starting after the selection and wrapping to the first row. */
val Player.State.upcomingEpisodes: List<EpisodeSnapshot>
  get() {
    val current = episode?.episodeKey ?: return emptyList()
    val index = queuedEpisodes.indexOfFirst { it.episodeKey == current }
    if (index < 0) {
      return emptyList()
    }
    return queuedEpisodes.drop(index + 1) + queuedEpisodes.take(index)
  }
