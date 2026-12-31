package software.ralf.storymile.mediacontrols

import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player as Media3Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import software.ralf.storymile.player.Player
import software.ralf.storymile.podcast.EpisodeSnapshot

/**
 * Exposes the selected episode to Android. The profile player owns the audio engine, queue, resume
 * position and skip settings across changes to the media session.
 */
@OptIn(UnstableApi::class)
internal class SessionPlayer(
  private val artwork: SessionArtwork,
  private val onStop: () -> Unit,
) : SimpleBasePlayer(Looper.getMainLooper()) {
  private val commands =
    Media3Player.Commands.Builder()
      .addAllReadOnlyCommands()
      .addAll(
        Media3Player.COMMAND_PLAY_PAUSE,
        Media3Player.COMMAND_SET_MEDIA_ITEM,
        Media3Player.COMMAND_STOP,
        Media3Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
        Media3Player.COMMAND_SEEK_BACK,
        Media3Player.COMMAND_SEEK_FORWARD,
        // Cars and headsets can send either variant of a track command.
        Media3Player.COMMAND_SEEK_TO_NEXT,
        Media3Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
        Media3Player.COMMAND_SEEK_TO_PREVIOUS,
        Media3Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
        Media3Player.COMMAND_RELEASE,
      )
      .build()
  val profile: StateFlow<MediaProfile?>
    field = MutableStateFlow<MediaProfile?>(null)
  private var published = SessionTimeline(Player.State())
  private var active = false
  private var prepared: EpisodeSnapshot? = null
  private var selection = 0L

  /** Resolve only the last request. Legacy controllers can start another lookup before it ends. */
  fun beginSelection(): Long = ++selection

  fun isCurrent(request: Long): Boolean = request == selection

  /** Media3 requests resumption between prepareFromMediaId and Play on an idle timeline. */
  fun preparedEpisode(): EpisodeSnapshot? = prepared

  /** A car can remain connected while the user replaces the phone profile. */
  fun attach(value: MediaProfile?) {
    if (value == null) {
      selection++
    }
    prepared = null
    active = false
    profile.value = value
    invalidateState()
  }

  /** Hide the timeline when only browsing, so Media3 removes the playback notification. */
  fun showPlayback(visible: Boolean) {
    active = visible
    invalidateState()
  }

  /** Call on the main thread when the profile player publishes a new state. */
  fun refresh() {
    val player = profile.value?.player ?: return
    if (SessionTimeline(player.state.value).changedSince(published)) {
      invalidateState()
    }
  }

  override fun getState(): State {
    // Media3 reads the state synchronously after each command, before collection can resume.
    val state = State.Builder().setAvailableCommands(commands)
    val owner = profile.value
    if (!active || owner == null) {
      return state.build()
    }
    val current = owner.player.state.value
    val previous = published
    published = SessionTimeline(current)
    val episode = current.episode ?: return state.build()
    val id = owner.catalog.mediaId(episode)
    val duration = current.durationMillis.takeIf { it > 0 }
    val metadata =
      MediaMetadata.Builder()
        .setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE)
        .setTitle(episode.episode.title)
        .setArtist(episode.podcastTitle)
        .setArtworkUri(artwork.uri(episode.artworkUrl))
        .setDurationMs(duration)
        .build()
    val item =
      MediaItemData.Builder(id)
        .setMediaItem(MediaItem.Builder().setMediaId(id).setMediaMetadata(metadata).build())
        .setIsSeekable(true)
        .setDurationUs(duration?.milliseconds?.inWholeMicroseconds ?: C.TIME_UNSET)
        .build()
    val suppression =
      if (current.isPlaybackSuppressed) {
        Media3Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS
      } else {
        Media3Player.PLAYBACK_SUPPRESSION_REASON_NONE
      }
    if (published.soughtSince(previous)) {
      // SimpleBasePlayer otherwise treats jumps under one second as clock drift.
      state.setPositionDiscontinuity(
        Media3Player.DISCONTINUITY_REASON_SEEK,
        published.positionMillis,
      )
    }
    return state
      .setPlaylist(listOf(item))
      .setPlayWhenReady(
        published.playWhenReady,
        Media3Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST,
      )
      .setPlaybackState(published.playbackState)
      .setPlaybackSuppressionReason(suppression)
      .setPlaybackParameters(PlaybackParameters(current.speed))
      .setContentPositionMs(published.positionMillis)
      .setSeekBackIncrementMs(published.skipMillis)
      .setSeekForwardIncrementMs(published.skipMillis)
      .build()
  }

  override fun handleSetMediaItems(
    mediaItems: List<MediaItem>,
    startIndex: Int,
    startPositionMs: Long,
  ): ListenableFuture<*> {
    // A browser may prepare a selection without asking to play it. Only a Play command
    // can insert the episode into the queue or start audio.
    val item = mediaItems.single()
    val episode = item.localConfiguration?.tag as? EpisodeSnapshot
    prepared = episode?.takeIf { profile.value?.catalog?.mediaId(it) == item.mediaId }
    return Futures.immediateVoidFuture()
  }

  override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
    val player = profile.value?.player ?: return Futures.immediateVoidFuture()
    if (playWhenReady) {
      // Media3 also calls Play after a failed resumption. A stopped session has no selection.
      val episode = prepared ?: player.state.value.episode?.takeIf { active }
      prepared = null
      episode?.let { player.play(it) }
    } else {
      selection++
      player.pause()
    }
    return Futures.immediateVoidFuture()
  }

  override fun handleSeek(
    mediaItemIndex: Int,
    positionMs: Long,
    seekCommand: Int,
  ): ListenableFuture<*> {
    val player = profile.value?.player ?: return Futures.immediateVoidFuture()
    val timeline = SessionTimeline(player.state.value)
    player.seekTo(timeline.seekPosition(command = seekCommand, positionMs = positionMs))
    return Futures.immediateVoidFuture()
  }

  override fun handleStop(): ListenableFuture<*> {
    selection++
    prepared = null
    profile.value?.player?.pause()
    onStop()
    return Futures.immediateVoidFuture()
  }

  // Closing the session must not release the profile's player.
  override fun handleRelease(): ListenableFuture<*> = Futures.immediateVoidFuture()
}
