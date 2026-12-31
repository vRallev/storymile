package software.ralf.storymile.mediacontrols

import androidx.media3.common.Player as Media3Player
import software.ralf.storymile.player.Player

/** The current episode's clock, including seeks the audio engine has yet to confirm. */
internal class SessionTimeline(private val state: Player.State) {
  val positionMillis = state.requestedSeekPositionMillis ?: state.positionMillis
  val skipMillis = state.skipIntervalSeconds * 1_000L
  val playWhenReady = state.playWhenReady || state.isPlaying
  val playbackState =
    when {
      state.episode == null || state.error != null -> Media3Player.STATE_IDLE
      state.isComplete -> Media3Player.STATE_ENDED
      // A pause during preparation must display Play, even before the source is ready.
      playWhenReady && !state.isPlaying && !state.isPlaybackSuppressed ->
        Media3Player.STATE_BUFFERING
      else -> Media3Player.STATE_READY
    }

  /** Media3 advances the clock between updates. Resync once a second and after each command. */
  fun changedSince(previous: SessionTimeline): Boolean =
    playbackState != previous.playbackState ||
      playWhenReady != previous.playWhenReady ||
      state.isPlaybackSuppressed != previous.state.isPlaybackSuppressed ||
      state.localEpisodeId != previous.state.localEpisodeId ||
      state.episode != previous.state.episode ||
      state.durationMillis != previous.state.durationMillis ||
      state.speed != previous.state.speed ||
      skipMillis != previous.skipMillis ||
      state.seekRequestId != previous.state.seekRequestId ||
      state.requestedSeekPositionMillis != previous.state.requestedSeekPositionMillis ||
      positionMillis / 1_000 != previous.positionMillis / 1_000

  /** A seek for the next episode restores its checkpoint as part of the episode change. */
  fun soughtSince(previous: SessionTimeline): Boolean =
    state.seekRequestId != previous.state.seekRequestId &&
      state.localEpisodeId == previous.state.localEpisodeId &&
      state.episode?.episodeKey == previous.state.episode?.episodeKey

  /** A relative skip uses the latest requested position, even between two session updates. */
  fun seekPosition(command: Int, positionMs: Long): Long =
    when (command) {
      Media3Player.COMMAND_SEEK_BACK -> positionMillis - skipMillis
      Media3Player.COMMAND_SEEK_FORWARD -> positionMillis + skipMillis
      // Track buttons must stay in the current episode. Media3 can pass TIME_UNSET
      // when our single-item timeline has no adjacent item.
      Media3Player.COMMAND_SEEK_TO_PREVIOUS,
      Media3Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> positionMillis - TRACK_SEEK_MILLIS
      Media3Player.COMMAND_SEEK_TO_NEXT,
      Media3Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> positionMillis + TRACK_SEEK_MILLIS
      else -> positionMs
    }

  private companion object {
    const val TRACK_SEEK_MILLIS = 15_000L
  }
}
