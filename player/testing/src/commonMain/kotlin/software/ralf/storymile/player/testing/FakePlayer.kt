package software.ralf.storymile.player.testing

import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.internal.SynchronizedObject
import kotlinx.coroutines.internal.synchronized
import software.ralf.storymile.player.Player
import software.ralf.storymile.podcast.QueuedEpisode

/** Records commands without changing audio state. Use [publish] to update the snapshot. */
@OptIn(InternalCoroutinesApi::class)
open class FakePlayer : Player {
  private val lock = SynchronizedObject()
  private val changes = MutableSharedFlow<Player.State>(extraBufferCapacity = Int.MAX_VALUE)

  final override val state: StateFlow<Player.State>
    field = MutableStateFlow(Player.State())

  // Subscribe before reading the snapshot so a test can publish again immediately.
  final override val updates: Flow<Player.State> =
    changes.onSubscription { emit(state.value) }.distinctUntilChanged()

  var toggleCount = 0
    private set

  var useDefaultSpeedCount = 0
    private set

  val playRequests: List<QueuedEpisode>
    field = mutableListOf<QueuedEpisode>()

  val seekRequests: List<Long>
    field = mutableListOf<Long>()

  val speedRequests: List<Float>
    field = mutableListOf<Float>()

  fun publish(value: Player.State) {
    updateState { value }
  }

  /**
   * Merges a change with the latest snapshot when tests and playback callbacks run concurrently.
   */
  protected fun updateState(change: (Player.State) -> Player.State) {
    synchronized(lock) {
      val next = change(state.value)
      if (next != state.value) {
        state.value = next
        check(changes.tryEmit(next))
      }
    }
  }

  override fun togglePlayback() {
    toggleCount++
  }

  override fun play(episode: QueuedEpisode) {
    playRequests += episode
  }

  override fun seekTo(positionMillis: Long) {
    seekRequests += positionMillis
  }

  override fun setSpeed(speed: Float) {
    speedRequests += speed
  }

  override fun useDefaultSpeed() {
    useDefaultSpeedCount++
  }
}
