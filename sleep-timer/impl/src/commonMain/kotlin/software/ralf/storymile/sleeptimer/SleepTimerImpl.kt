package software.ralf.storymile.sleeptimer

import dev.zacsweers.metro.SingleIn
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import software.ralf.app.platform.inject.metro.ContributesScoped
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.Scoped
import software.ralf.app.platform.scope.coroutine.MainCoroutineDispatcher
import software.ralf.app.platform.scope.coroutine.coroutineScope
import software.ralf.storymile.player.Player
import software.ralf.storymile.sleeptimer.SleepTimer.State
import software.ralf.storymile.user.UserScope

/** Runs only while a timer is set. All commands and player observations use the main dispatcher. */
@SingleIn(UserScope::class)
@ContributesScoped(UserScope::class)
class SleepTimerImpl(
  private val player: Player,
  private val clock: Clock,
  @MainCoroutineDispatcher private val mainDispatcher: CoroutineDispatcher,
) : SleepTimer, Scoped {
  override val state: StateFlow<State>
    field = MutableStateFlow<State>(State.Off)

  private var scope: CoroutineScope? = null
  private var timer: Job? = null
  private var deadline: Instant? = null

  override fun onEnterScope(scope: Scope) {
    this.scope = scope.coroutineScope(mainDispatcher)
  }

  override fun onExitScope() {
    scope = null
    cancel()
  }

  override fun start(duration: Duration) {
    require(duration.isPositive() && duration.isFinite())
    val scope = scope ?: return
    if (player.state.value.episode == null) {
      return
    }
    cancel()
    deadline = clock.now() + duration
    state.value = State.Countdown(remaining = duration, duration = duration)
    // Subscribe before another command can empty and refill the queue in the same turn.
    timer =
      scope.launch(start = CoroutineStart.UNDISPATCHED) {
        launch { countDown() }
        player.updates.first { it.episode == null }
        cancel()
      }
  }

  override fun endOfEpisode() {
    val scope = scope ?: return
    val current = player.state.value
    val episode = current.episode ?: return
    if (current.isComplete) {
      return
    }
    cancel()
    // The player must decide about autoplay before an observer can see the next selection.
    player.setPauseAtEndOfEpisode(true)
    state.value = State.EndOfEpisode
    timer =
      scope.launch(start = CoroutineStart.UNDISPATCHED) {
        player.updates.first { next ->
          // Feed refreshes can change the GUID. Previews have no local ID.
          next.isComplete ||
            next.localEpisodeId != current.localEpisodeId ||
            (current.localEpisodeId == null && next.episode?.episodeKey != episode.episodeKey)
        }
        cancel()
      }
  }

  override fun extend(duration: Duration) {
    require(duration.isPositive() && duration.isFinite())
    val current = state.value as? State.Countdown ?: return
    // The listener can extend between ticks. Keep the fraction left on the original deadline.
    val extended = checkNotNull(deadline) + duration
    deadline = extended
    state.value =
      State.Countdown(remaining = extended - clock.now(), duration = current.duration + duration)
  }

  override fun cancel() {
    timer?.cancel()
    timer = null
    deadline = null
    if (state.value == State.EndOfEpisode) {
      player.setPauseAtEndOfEpisode(false)
    }
    state.value = State.Off
  }

  /** Recheck wall time after each wakeup so delayed ticks and device sleep cannot add time. */
  private suspend fun countDown() {
    while (true) {
      val current = state.value as? State.Countdown ?: return
      val remaining = checkNotNull(deadline) - clock.now()
      if (remaining <= Duration.ZERO) {
        cancel()
        player.pause()
        return
      }
      state.value = current.copy(remaining = remaining)
      delay(minOf(remaining, 1.seconds))
    }
  }
}
