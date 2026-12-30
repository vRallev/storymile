package software.ralf.storymile.mediacontrols

import androidx.media3.common.Player as Media3Player
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import kotlin.test.Test
import software.ralf.storymile.player.Player
import software.ralf.storymile.player.testing.PreviewTestPlayer

class SessionTimelineTest {
  private val playing =
    PreviewTestPlayer().apply { showPreview() }.state.value.copy(playWhenReady = true)

  @Test
  fun `a pause during buffering still offers resume`() {
    val preparing = playing.copy(isPlaying = false, isReady = false)
    val loading = SessionTimeline(preparing)
    assertThat(loading.playbackState).isEqualTo(Media3Player.STATE_BUFFERING)
    assertThat(loading.playWhenReady).isTrue()

    val paused = SessionTimeline(preparing.copy(playWhenReady = false))
    assertThat(paused.changedSince(loading)).isTrue()
    assertThat(paused.playbackState).isEqualTo(Media3Player.STATE_READY)
    assertThat(paused.playWhenReady).isFalse()
  }

  @Test
  fun `a focus interruption preserves play intent without reporting buffering`() {
    val interrupted = SessionTimeline(playing.copy(isPlaying = false, isPlaybackSuppressed = true))
    assertThat(interrupted.changedSince(SessionTimeline(playing))).isTrue()
    assertThat(interrupted.playbackState).isEqualTo(Media3Player.STATE_READY)
    assertThat(interrupted.playWhenReady).isTrue()
  }

  @Test
  fun `progress ticks wait for the next second but new episodes and seeks update immediately`() {
    val original = SessionTimeline(playing)
    val tick = playing.copy(positionMillis = playing.positionMillis + 100)
    assertThat(SessionTimeline(tick).changedSince(original)).isFalse()
    val nextSecond = playing.copy(positionMillis = playing.positionMillis + 1_000)
    assertThat(SessionTimeline(nextSecond).changedSince(original)).isTrue()
    val next = SessionTimeline(tick.copy(episode = playing.queuedEpisodes[1], seekRequestId = 1))
    assertThat(next.changedSince(original)).isTrue()
    assertThat(next.soughtSince(original)).isFalse()
    val sought = SessionTimeline(tick.copy(seekRequestId = 1))
    assertThat(sought.changedSince(original)).isTrue()
    assertThat(sought.soughtSince(original)).isTrue()
    assertThat(SessionTimeline(Player.State()).changedSince(original)).isTrue()
  }

  @Test
  fun `skip buttons use the profile interval from the pending seek but scrubbing is absolute`() {
    val timeline =
      SessionTimeline(playing.copy(requestedSeekPositionMillis = 80_000, skipIntervalSeconds = 30))
    assertThat(timeline.positionMillis).isEqualTo(80_000L)
    assertThat(timeline.seekPosition(command = Media3Player.COMMAND_SEEK_BACK, positionMs = 1_000))
      .isEqualTo(50_000L)
    assertThat(
        timeline.seekPosition(command = Media3Player.COMMAND_SEEK_FORWARD, positionMs = 1_000),
      )
      .isEqualTo(110_000L)
    assertThat(
        timeline.seekPosition(
          command = Media3Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
          positionMs = 1_000,
        ),
      )
      .isEqualTo(1_000L)
  }
}
