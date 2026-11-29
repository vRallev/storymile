package software.ralf.storymile.player

import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import software.ralf.app.platform.inject.metro.ContributesScoped
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.Scoped
import software.ralf.app.platform.scope.coroutine.MainCoroutineDispatcher
import software.ralf.app.platform.scope.coroutine.launch
import software.ralf.storymile.podcast.QueueRepository
import software.ralf.storymile.podcast.QueuedEpisode
import software.ralf.storymile.user.UserScope

@SingleIn(UserScope::class)
@ContributesScoped(UserScope::class)
class PlayerImpl(
  private val audioPlayer: Lazy<AudioPlayer>,
  private val queueRepository: QueueRepository,
  private val audioSourceResolver: AudioSourceResolver,
  private val episodeByteStore: Lazy<EpisodeByteStore>,
  @MainCoroutineDispatcher private val mainDispatcher: CoroutineDispatcher,
) : Player, Scoped {
  override val state: StateFlow<Player.State>
    field = MutableStateFlow(Player.State())

  private val audioStarted = CompletableDeferred<AudioPlayer>()
  private val played = mutableSetOf<Pair<String, String>>()
  private val queue: List<QueuedEpisode>
    get() = queueRepository.episodes.value.orEmpty()

  private var source: String? = null
  private var pendingSeekMillis: Long? = null
  private var seekRequestId = 0
  private var closed = false
  private var playRequested = false
  private var observedPlayIntent = false
  private var retriedFreshSource = false

  override fun onEnterScope(scope: Scope) {
    scope.launch(mainDispatcher) {
      try {
        if (closed) {
          return@launch
        }
        scope.launch(mainDispatcher) {
          queueRepository.episodes.filterNotNull().collect { updateQueue(it) }
        }
        audioStarted.await().state.collect { updateAudioState(it) }
      } catch (exception: Throwable) {
        if (exception is CancellationException) {
          throw exception
        }
        pendingSeekMillis = null
        state.update {
          it.copy(
            isPlaying = false,
            playWhenReady = false,
            isPlaybackSuppressed = false,
            requestedSeekPositionMillis = null,
            error = exception.message ?: "Playback failed",
          )
        }
      }
    }
  }

  override fun onExitScope() {
    closed = true
    pendingSeekMillis = null
    if (audioPlayer.isInitialized()) {
      audioPlayer.value.close()
    }
    state.update {
      it.copy(
        isPlaying = false,
        playWhenReady = false,
        isPlaybackSuppressed = false,
        requestedSeekPositionMillis = null,
      )
    }
  }

  override fun togglePlayback() {
    if (closed) {
      return
    }
    val current = state.value
    val episode = current.episode ?: return
    if (source == null || current.isComplete || current.error != null) {
      val next = if (current.isComplete) queue.firstOrNull() else episode
      next?.let { play(it) }
      return
    }
    playRequested = !playRequested
    state.update { it.copy(playWhenReady = playRequested) }
    if (!playRequested) {
      audioPlayer.value.pause()
    } else {
      retriedFreshSource = false
      audioPlayer.value.play()
    }
  }

  override fun play(episode: QueuedEpisode) {
    if (closed) {
      return
    }
    val selected = queue.find { it.matches(episode) } ?: return
    if (state.value.isComplete) {
      played.clear()
    }
    played.remove(selected.key)
    startQueuedEpisode(selected)
  }

  override fun seekTo(positionMillis: Long) {
    val current = state.value
    if (closed || source == null || current.episode == null || current.error != null) {
      return
    }
    seekRequestId++
    if (current.isReady) {
      applySeek(positionMillis)
    } else {
      pendingSeekMillis = positionMillis
      showRequestedSeek(positionMillis)
    }
  }

  private fun applySeek(positionMillis: Long) {
    pendingSeekMillis = null
    val position = showRequestedSeek(positionMillis)
    audioPlayer.value.seekTo(positionMillis = position, requestId = seekRequestId)
  }

  private fun showRequestedSeek(positionMillis: Long): Long {
    val limit = state.value.durationMillis.takeIf { it > 0 } ?: Long.MAX_VALUE
    val position = positionMillis.coerceIn(0, limit)
    state.update { it.copy(requestedSeekPositionMillis = position, seekRequestId = seekRequestId) }
    return position
  }

  override fun setSpeed(speed: Float) {
    if (closed || !speed.isFinite() || (source == null && state.value.episode == null)) {
      return
    }
    val supportedSpeed = speed.coerceIn(0.75f, 2f)
    if (source != null) {
      audioPlayer.value.setSpeed(supportedSpeed)
    }
    state.update { it.copy(speed = supportedSpeed) }
  }

  private fun updateQueue(episodes: List<QueuedEpisode>) {
    if (closed) {
      return
    }
    if (played.isNotEmpty()) {
      played.retainAll(episodes.mapTo(mutableSetOf()) { it.key })
    }
    val snapshot = state.value
    val current = snapshot.episode?.let { previous -> episodes.find { it.matches(previous) } }
    val next = episodes.firstOrNull { !it.wasPlayed() }
    when {
      current != null && source != null && (!snapshot.isComplete || next == null) ->
        state.update { it.copy(episode = current, upcomingEpisodes = upcoming(current, episodes)) }
      current == null && playRequested && next != null -> startQueuedEpisode(next)
      next != null -> selectPaused(next)
      else -> {
        played.clear()
        selectPaused(episodes.firstOrNull())
      }
    }
  }

  private fun updateAudioState(audio: AudioPlayer.State) {
    if (closed || source == null || audio.source != source || state.value.isComplete) {
      return
    }
    if (retryWithFreshSource(audio)) {
      return
    }
    updatePlayIntent(audio)
    val error =
      audio.error ?: if (audio.requiresFreshSource) "The episode changed during playback." else null
    val ended = audio.hasEnded && error == null && !isSeekOutstanding(audio)
    if (ended && advanceEpisode()) {
      return
    }
    publishAudioState(audio = audio, error = error, ended = ended)
    if (audio.isReady) {
      pendingSeekMillis?.let { applySeek(it) }
    }
  }

  private fun publishAudioState(audio: AudioPlayer.State, error: String?, ended: Boolean) {
    if (ended || error != null) {
      playRequested = false
      pendingSeekMillis = null
    }
    val seekFinished = error != null || !isSeekOutstanding(audio)
    state.update {
      it.copy(
        positionMillis = audio.positionMillis,
        durationMillis =
          audio.durationMillis.takeIf { duration -> duration > 0 }
            ?: (it.episode?.episode?.duration?.inWholeMilliseconds ?: 0),
        isPlaying = audio.isPlaying,
        playWhenReady = playRequested,
        isPlaybackSuppressed = audio.isPlaybackSuppressed,
        isReady = audio.isReady,
        error = error,
        isComplete = ended,
        requestedSeekPositionMillis = it.requestedSeekPositionMillis.takeUnless { seekFinished },
      )
    }
  }

  private fun isSeekOutstanding(audio: AudioPlayer.State): Boolean =
    state.value.requestedSeekPositionMillis != null && audio.appliedSeekRequestId != seekRequestId

  private fun retryWithFreshSource(audio: AudioPlayer.State): Boolean {
    if (!audio.requiresFreshSource || !playRequested || retriedFreshSource) {
      return false
    }
    val episode = state.value.episode ?: return false
    startQueuedEpisode(episode = episode, isFreshSourceRetry = true)
    return true
  }

  private fun advanceEpisode(): Boolean {
    val current = state.value.episode ?: return true
    val entries = queue
    if (entries.none { it.matches(current) }) {
      return true // The queue collector handles removal of the current episode.
    }
    played += current.key
    val next = entries.firstOrNull { !it.wasPlayed() } ?: return false
    if (playRequested) {
      startQueuedEpisode(next)
    } else {
      selectPaused(next)
    }
    return true
  }

  private fun updatePlayIntent(audio: AudioPlayer.State) {
    if (observedPlayIntent && !audio.isPlaying && !audio.playWhenReady && !audio.hasEnded) {
      playRequested = false
    }
    observedPlayIntent = audio.playWhenReady || audio.isPlaying
  }

  private fun startQueuedEpisode(episode: QueuedEpisode, isFreshSourceRetry: Boolean = false) {
    retriedFreshSource = isFreshSourceRetry
    pendingSeekMillis = null
    state.value = selection(episode).copy(playWhenReady = true)
    try {
      load(
        source = audioSourceResolver.resolve(episode.episode.enclosure.url),
        episode = episode,
      )
    } catch (exception: Exception) {
      if (exception is CancellationException) {
        throw exception
      }
      playRequested = false
      state.update {
        it.copy(playWhenReady = false, error = exception.message ?: "Playback failed")
      }
    }
  }

  private fun selectPaused(episode: QueuedEpisode?) {
    val hadSource = source != null
    source = null
    pendingSeekMillis = null
    playRequested = false
    observedPlayIntent = false
    state.value = selection(episode)
    if (hadSource) {
      episodeByteStore.value.retainEpisode(null)
      if (audioPlayer.isInitialized()) {
        audioPlayer.value.clear()
      }
    }
  }

  private fun selection(episode: QueuedEpisode?): Player.State =
    Player.State(
      title = episode?.episode?.title,
      durationMillis = episode?.episode?.duration?.inWholeMilliseconds ?: 0,
      speed = state.value.speed,
      episode = episode,
      upcomingEpisodes = episode?.let { upcoming(it, queue) }.orEmpty(),
      seekRequestId = seekRequestId,
    )

  private fun upcoming(episode: QueuedEpisode, entries: List<QueuedEpisode>): List<QueuedEpisode> =
    entries.filter {
      !it.matches(episode) && !it.wasPlayed()
    }

  private fun load(source: String, episode: QueuedEpisode) {
    this.source = source
    observedPlayIntent = false
    playRequested = true
    val cacheKey =
      EpisodeByteStore.cacheKey(feedUrl = episode.feedUrl, episodeId = episode.episode.id)
    episodeByteStore.value.retainEpisode(cacheKey)
    val audio = audioPlayer.value
    if (source == episode.episode.enclosure.url) {
      audio.loadEpisode(source = source, cacheKey = cacheKey)
    } else {
      audio.load(source)
    }
    audio.setSpeed(state.value.speed)
    audioStarted.complete(audio)
    audio.play()
  }

  private fun QueuedEpisode.matches(other: QueuedEpisode): Boolean =
    feedUrl == other.feedUrl && episode.id == other.episode.id

  private fun QueuedEpisode.wasPlayed(): Boolean = played.isNotEmpty() && key in played

  private val QueuedEpisode.key: Pair<String, String>
    get() = feedUrl to episode.id
}
