package software.ralf.storymile.player

import android.app.Application
import android.os.Looper
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player as Media3Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ForScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import software.ralf.app.platform.scope.coroutine.MainCoroutineDispatcher
import software.ralf.storymile.user.UserScope

@ContributesBinding(UserScope::class)
class AndroidAudioPlayer(
  private val application: Application,
  @ForScope(UserScope::class) private val coroutineScope: CoroutineScope,
  @MainCoroutineDispatcher private val mainDispatcher: CoroutineDispatcher,
  private val episodeByteStore: EpisodeByteStore,
) : AudioPlayer() {
  override val state: StateFlow<State>
    field = MutableStateFlow(State())

  private var player: ExoPlayer? = null
  private var episodeBytes: EpisodeBytes? = null
  private var listener: Media3Player.Listener? = null
  private var polling: Job? = null
  private var durationObservation: Job? = null
  private var speed = 1f
  private var closed = false

  override fun load(source: String) = loadSource(source = source, cacheKey = null)

  override fun loadEpisode(source: String, cacheKey: String) =
    loadSource(source = source, cacheKey = cacheKey)

  @OptIn(UnstableApi::class)
  private fun loadSource(source: String, cacheKey: String?) {
    if (closed) {
      return
    }
    releasePlayer()
    state.value = State(source = source)
    try {
      val uri = source.toUri()
      val item = MediaItem.fromUri(uri)
      val bytes =
        if (cacheKey != null && uri.scheme?.lowercase() in listOf("http", "https")) {
          EstimatingEpisodeBytes(episodeByteStore.open(source = source, cacheKey = cacheKey))
        } else {
          null
        }
      episodeBytes = bytes
      val engine =
        ExoPlayer.Builder(application)
          // Keep the CPU awake during screen-off playback. ExoPlayer releases the lock on pause.
          .setWakeMode(C.WAKE_MODE_LOCAL)
          .setAudioAttributes(
            AudioAttributes.Builder()
              .setUsage(C.USAGE_MEDIA)
              .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
              .build(),
            true,
          )
          .setHandleAudioBecomingNoisy(true)
          .build()
      player = engine
      val events =
        object : Media3Player.Listener {
          override fun onEvents(player: Media3Player, events: Media3Player.Events) {
            if (this@AndroidAudioPlayer.player === engine) {
              publish(engine)
            }
          }

          override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (this@AndroidAudioPlayer.player !== engine) {
              return
            }
            polling?.cancel()
            polling =
              if (isPlaying) {
                coroutineScope.launch(mainDispatcher) {
                  while (isActive) {
                    delay(100)
                    publish(engine)
                  }
                }
              } else {
                null
              }
          }

          override fun onPlayerError(error: PlaybackException) {
            if (this@AndroidAudioPlayer.player === engine) {
              fail(error)
            }
          }
        }
      listener = events
      engine.addListener(events)
      engine.playbackParameters = PlaybackParameters(speed, 1f)
      if (bytes == null) {
        engine.setMediaItem(item)
      } else {
        // Position polling starts only when Media3 plays. Publish the estimate while it buffers.
        durationObservation =
          coroutineScope.launch(mainDispatcher) {
            bytes.estimatedDurationMillis.collect { estimate ->
              state.value = state.value.copy(estimatedDurationMillis = estimate)
            }
          }
        val mediaSource =
          ProgressiveMediaSource.Factory { EpisodeDataSource(bytes) }
            .setLoadErrorHandlingPolicy(EpisodeLoadErrorPolicy())
        engine.setMediaSource(mediaSource.createMediaSource(item))
      }
      engine.prepare()
    } catch (exception: Throwable) {
      fail(exception)
    }
  }

  override fun play() {
    command { engine ->
      if (engine.playbackState == Media3Player.STATE_ENDED) {
        engine.seekTo(0)
      }
      engine.play()
    }
  }

  override fun clear() {
    if (!closed) {
      releasePlayer()
      state.value = State()
    }
  }

  override fun pause() {
    command { it.pause() }
  }

  override fun seekTo(positionMillis: Long, requestId: Int) {
    command(seekRequestId = requestId) { engine ->
      val duration = engine.duration.takeIf { it >= 0 }
      val position = positionMillis.coerceAtLeast(0)
      engine.seekTo(duration?.let { position.coerceAtMost(it) } ?: position)
    }
  }

  override fun setSpeed(speed: Float) {
    if (!speed.isFinite() || speed <= 0 || closed) {
      return
    }
    this.speed = speed
    command { it.playbackParameters = PlaybackParameters(speed, 1f) }
  }

  override fun close() {
    if (player == null || Looper.myLooper() == Looper.getMainLooper()) {
      closeOnMain()
    } else {
      runBlocking(mainDispatcher) { closeOnMain() }
    }
  }

  private fun closeOnMain() {
    closed = true
    releasePlayer()
    state.value =
      state.value.copy(
        isPlaying = false,
        playWhenReady = false,
        isReady = false,
        isPlaybackSuppressed = false,
        estimatedDurationMillis = null,
      )
  }

  private fun command(seekRequestId: Int? = null, block: (ExoPlayer) -> Unit) {
    val engine = player ?: return
    if (closed || state.value.error != null) {
      return
    }
    try {
      block(engine)
      publish(engine = engine, seekRequestId = seekRequestId)
    } catch (exception: Throwable) {
      fail(exception)
    }
  }

  private fun publish(engine: ExoPlayer, seekRequestId: Int? = null) {
    val duration = engine.duration.takeIf { it >= 0 }
    state.value =
      state.value.copy(
        positionMillis = engine.currentPosition.coerceIn(0, duration ?: Long.MAX_VALUE),
        durationMillis = duration ?: 0,
        isPlaying = engine.isPlaying,
        playWhenReady = engine.playWhenReady && engine.playbackState != Media3Player.STATE_ENDED,
        isPlaybackSuppressed =
          engine.playbackSuppressionReason != Media3Player.PLAYBACK_SUPPRESSION_REASON_NONE,
        isReady =
          state.value.isReady ||
            engine.playbackState == Media3Player.STATE_READY ||
            engine.playbackState == Media3Player.STATE_ENDED,
        hasEnded = engine.playbackState == Media3Player.STATE_ENDED,
        appliedSeekRequestId = seekRequestId ?: state.value.appliedSeekRequestId,
      )
  }

  private fun fail(error: Throwable) {
    val representationChange = error.representationChange()
    releasePlayer()
    state.value =
      state.value.copy(
        isPlaying = false,
        playWhenReady = false,
        isReady = false,
        hasEnded = false,
        error = representationChange?.message ?: error.message ?: "Could not play audio.",
        isPlaybackSuppressed = false,
        requiresFreshSource = representationChange != null,
        estimatedDurationMillis = null,
      )
  }

  private fun releasePlayer() {
    durationObservation?.cancel()
    durationObservation = null
    polling?.cancel()
    polling = null
    val previous = player
    player = null
    listener?.let { previous?.removeListener(it) }
    listener = null
    episodeBytes?.close()
    episodeBytes = null
    previous?.release()
  }

  private fun Throwable.representationChange(): EpisodeRepresentationChangedException? =
    generateSequence(this) { it.cause }
      .filterIsInstance<EpisodeRepresentationChangedException>()
      .firstOrNull()

  @OptIn(UnstableApi::class)
  private inner class EpisodeLoadErrorPolicy : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
      if (loadErrorInfo.exception.representationChange() != null) {
        C.TIME_UNSET
      } else {
        super.getRetryDelayMsFor(loadErrorInfo)
      }
  }
}
