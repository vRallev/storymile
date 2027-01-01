package software.ralf.storymile.player

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.SingleIn
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.stateIn
import software.ralf.storymile.database.EpisodeProgressDatabase
import software.ralf.storymile.logging.Logger.Companion.logger
import software.ralf.storymile.player.EpisodeListPlayback.Progress
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.podcast.EpisodeProgress
import software.ralf.storymile.podcast.EpisodeProgressRepository
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.user.UserScope
import software.ralf.storymile.util.mapStateFlow

/** Share one observation across visible rows. Playback startup only needs the smaller queue. */
@SingleIn(UserScope::class)
@ContributesBinding(UserScope::class)
class EpisodeListPlaybackImpl(
  player: Player,
  preferences: PlaybackPreferences,
  repository: EpisodeProgressRepository,
  database: EpisodeProgressDatabase,
  @ForScope(UserScope::class) coroutineScope: CoroutineScope,
) : EpisodeListPlayback {
  private val snapshots =
    combine(
        player.state.map { it.current() }.distinctUntilChanged(),
        preferences.state,
        repository.queuedProgress,
        database.storedProgress
          .retryWhen { cause, _ ->
            if (cause !is Exception) {
              throw cause
            }
            currentCoroutineContext().ensureActive()
            // The database can stop before this observer during user scope exit.
            if (cause !is CancellationException) {
              this@EpisodeListPlaybackImpl.logger.e(cause) { "Could not read listening progress." }
            }
            delay(5.seconds)
            true
          }
          .onStart { emit(emptyMap()) },
      ) { current, settings, queued, stored ->
        Snapshot(current = current, settings = settings, queued = queued.orEmpty(), stored = stored)
      }
      .stateIn(
        scope = coroutineScope,
        started =
          SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000, replayExpirationMillis = 0),
        initialValue = Snapshot(),
      )

  override fun progress(episode: EpisodeSnapshot): StateFlow<Progress?> = snapshots.mapStateFlow {
    it.progress(episode)
  }

  /** Ignore transport ticks within one second and passive selection of a completed episode. */
  private fun Player.State.current(): Current? {
    val key = episode?.episodeKey ?: return null
    if (!isPlaying && !isReady && !isComplete && requestedSeekPositionMillis == null) {
      return null
    }
    val position = (requestedSeekPositionMillis ?: positionMillis).coerceAtLeast(0)
    return Current(
      key = key,
      position =
        if (isPlaying && requestedSeekPositionMillis == null) {
          (position / 1000).seconds
        } else {
          position.milliseconds
        },
      duration = durationMillis.takeIf { it > 0 }?.milliseconds,
      isPlaying = isPlaying,
      isComplete = isComplete,
    )
  }

  private data class Current(
    val key: EpisodeKey,
    val position: Duration,
    val duration: Duration?,
    val isPlaying: Boolean,
    val isComplete: Boolean,
  )

  private data class Snapshot(
    val current: Current? = null,
    val settings: PlaybackPreferences.State = PlaybackPreferences.State(),
    val queued: Map<EpisodeKey, EpisodeProgress> = emptyMap(),
    val stored: Map<EpisodeKey, EpisodeProgress> = emptyMap(),
  ) {
    fun progress(episode: EpisodeSnapshot): Progress? {
      val key = episode.episodeKey
      // Pending queue writes win over Room. Live playback wins even in the completion window.
      val live = current?.takeIf { it.key == key }
      val saved = queued[key] ?: stored[key]
      val position = live?.position ?: saved?.position ?: return null
      if (live?.isComplete ?: (saved?.isCompleted == true)) {
        return Progress(
          fraction = 1f,
          remaining = Duration.ZERO,
          isPlaying = false,
          isCompleted = true,
        )
      }
      val playing = live?.isPlaying == true
      if (!playing && position == Duration.ZERO) {
        return null
      }
      val duration =
        (live?.duration ?: episode.episode.duration)?.takeIf {
          it.isFinite() && it > Duration.ZERO
        }
      val speed =
        if (settings.adjustTimesForSpeed) {
          settings.showSpeeds[key.feedUrl] ?: settings.defaultSpeed
        } else {
          1f
        }
      // A stale feed estimate cannot prove completion.
      return Progress(
        fraction = duration?.let { (position / it).toFloat().coerceIn(0f, 1f) },
        // Use the exact rate so 78 seconds at 1.3× does not round up to two minutes.
        remaining =
          duration
            ?.takeIf { it > position }
            ?.let { (it - position) * 10 / PlaybackSpeed.toTenths(speed) },
        isPlaying = playing,
        isCompleted = false,
      )
    }
  }
}
