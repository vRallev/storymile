package software.ralf.storymile.player.testing

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import software.ralf.storymile.player.PlaybackPreferences
import software.ralf.storymile.player.PlaybackSpeed

/** Keeps profile settings and show speeds in memory. */
class FakePlaybackPreferences(initialSpeed: Float = 1f) : PlaybackPreferences {
  override val state: StateFlow<PlaybackPreferences.State>
    field = MutableStateFlow(PlaybackPreferences.State(defaultSpeed = initialSpeed))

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

  override fun setAdjustTimesForSpeed(enabled: Boolean) {
    state.update { it.copy(adjustTimesForSpeed = enabled) }
  }

  override fun setSkipIntervalSeconds(seconds: Int) {
    if (seconds in PlaybackPreferences.skipIntervalsInSeconds) {
      state.update { it.copy(skipIntervalSeconds = seconds) }
    }
  }

  override fun setRewindOnResumeSeconds(seconds: Int) {
    if (seconds in PlaybackPreferences.rewindOnResumeOptionsInSeconds) {
      state.update { it.copy(rewindOnResumeSeconds = seconds) }
    }
  }
}
