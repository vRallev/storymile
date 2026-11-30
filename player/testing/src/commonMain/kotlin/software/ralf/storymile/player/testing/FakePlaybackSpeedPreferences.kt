package software.ralf.storymile.player.testing

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import software.ralf.storymile.player.PlaybackSpeed
import software.ralf.storymile.player.PlaybackSpeedPreferences

/** Keeps profile and show speeds in memory. */
class FakePlaybackSpeedPreferences(initialSpeed: Float = 1f) : PlaybackSpeedPreferences {
  override val state: StateFlow<PlaybackSpeedPreferences.State>
    field = MutableStateFlow(PlaybackSpeedPreferences.State(defaultSpeed = initialSpeed))

  override fun setDefaultSpeed(speed: Float) {
    if (speed.isFinite()) {
      state.update { it.copy(defaultSpeed = PlaybackSpeed.toTenths(speed) / 10f) }
    }
  }

  override fun setShowSpeed(feedUrl: String, speed: Float?) {
    if (speed == null) {
      state.update { it.copy(showSpeeds = it.showSpeeds - feedUrl) }
    } else if (speed.isFinite()) {
      val value = PlaybackSpeed.toTenths(speed) / 10f
      state.update { it.copy(showSpeeds = it.showSpeeds + (feedUrl to value)) }
    }
  }
}
