package software.ralf.storymile.player.testing

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import software.ralf.storymile.player.Player
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.util.StateWithUpdates

/** Records commands without changing audio state. Use [publish] to update the snapshot. */
open class FakePlayer : Player {
  private val publisher = StateWithUpdates(Player.State())
  final override val state: StateFlow<Player.State> = publisher.state
  final override val updates: Flow<Player.State> = publisher.updates

  var toggleCount = 0
    private set

  var pauseCount = 0
    private set

  var pausesAtEndOfEpisode = false
    private set

  var useDefaultSpeedCount = 0
    private set

  val playRequests: List<EpisodeSnapshot>
    field = mutableListOf<EpisodeSnapshot>()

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
    publisher.update(change)
  }

  override fun togglePlayback() {
    toggleCount++
  }

  override fun pause() {
    pauseCount++
  }

  override fun setPauseAtEndOfEpisode(enabled: Boolean) {
    pausesAtEndOfEpisode = enabled
  }

  override fun play(episode: EpisodeSnapshot) {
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
