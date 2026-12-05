package software.ralf.storymile.player

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import software.ralf.storymile.user.UserScope

@ContributesBinding(UserScope::class)
class WasmJsAudioPlayer
internal constructor(
  private val coroutineScope: CoroutineScope,
  private val openEpisode: (String, String) -> EpisodeBytes,
) : AudioPlayer() {
  override val state: StateFlow<State>
    field = MutableStateFlow(State())

  private val transport =
    createBrowserAudioTransport {
      source,
      position,
      duration,
      playing,
      playWhenReady,
      ready,
      ended,
      error,
      appliedSeekRequestId ->
      state.value =
        State(
          source = source,
          positionMillis = (position * 1_000).toLong(),
          durationMillis = (duration * 1_000).toLong(),
          estimatedDurationMillis = state.value.estimatedDurationMillis,
          isPlaying = playing,
          playWhenReady = playWhenReady,
          isReady = ready,
          hasEnded = ended,
          error = error,
          appliedSeekRequestId = appliedSeekRequestId,
        )
    }

  @Inject
  constructor(
    @ForScope(UserScope::class) coroutineScope: CoroutineScope,
    byteStore: EpisodeByteStore,
  ) : this(
    coroutineScope = coroutineScope,
    openEpisode = { source, key -> byteStore.open(source = source, cacheKey = key) },
  )

  override fun prepareForPlayback() {
    transport.prepareForPlayback()
  }

  override fun load(source: String) {
    transport.load(source = source, managed = null)
  }

  override fun loadEpisode(source: String, cacheKey: String) {
    val isHttp =
      source.startsWith("https://", ignoreCase = true) ||
        source.startsWith("http://", ignoreCase = true)
    if (!isHttp || !isBrowserEpisodeMediaAvailable()) {
      load(source)
      return
    }
    val episode = EstimatingEpisodeBytes(openEpisode(source, cacheKey))
    val managed =
      openBrowserEpisodeSource(episode = episode, coroutineScope = coroutineScope) { estimate ->
        state.update { it.copy(estimatedDurationMillis = estimate) }
      }
    if (managed == null) {
      episode.close()
    }
    transport.load(source = source, managed = managed)
  }

  override fun clear() {
    transport.clear()
  }

  override fun play() {
    transport.play()
  }

  override fun pause() {
    transport.pause()
  }

  override fun seekTo(positionMillis: Long, requestId: Int) {
    transport.seekTo(seconds = positionMillis.toDouble() / 1_000, requestId = requestId)
  }

  override fun setSpeed(speed: Float) {
    transport.setSpeed(speed.toDouble())
  }

  override fun close() {
    transport.close()
    state.value = State()
  }
}
