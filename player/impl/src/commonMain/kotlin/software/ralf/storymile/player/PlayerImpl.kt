package software.ralf.storymile.player

import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import software.ralf.app.platform.inject.metro.ContributesScoped
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.Scoped
import software.ralf.app.platform.scope.coroutine.MainCoroutineDispatcher
import software.ralf.app.platform.scope.coroutine.launch
import software.ralf.storymile.podcast.EpisodeHistoryRepository
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.podcast.EpisodeProgressRepository
import software.ralf.storymile.podcast.LocalEpisodeId
import software.ralf.storymile.podcast.QueueRepository
import software.ralf.storymile.podcast.QueuedEpisode
import software.ralf.storymile.podcast.progress
import software.ralf.storymile.user.UserScope

@SingleIn(UserScope::class)
@ContributesScoped(UserScope::class)
class PlayerImpl(
  private val audioPlayer: Lazy<AudioPlayer>,
  private val queueRepository: QueueRepository,
  private val progressRepository: EpisodeProgressRepository,
  private val lastPlayedEpisode: LastPlayedEpisode,
  private val historyRepository: EpisodeHistoryRepository,
  private val audioSourceResolver: AudioSourceResolver,
  private val episodeByteStore: Lazy<EpisodeByteStore>,
  private val speedPreferences: PlaybackSpeedPreferences,
  @MainCoroutineDispatcher private val mainDispatcher: CoroutineDispatcher,
) : Player, Scoped {
  override val state: StateFlow<Player.State>
    field = MutableStateFlow(Player.State())

  private val audioStarted = CompletableDeferred<AudioPlayer>()
  private val played = mutableSetOf<LocalEpisodeId>()

  /**
   * Episode chosen by Play while its queue entry or saved progress is still loading. [updateQueue]
   * starts it when both arrive. Only the latest selection can start playback after an insert.
   */
  private var pendingPlay: EpisodeKey? = null

  private var queue = emptyList<QueueEntry>()
  private var restoredEpisodeId: LocalEpisodeId? = null
  private var source: String? = null
  private var sourceDurationMillis: Long? = null
  private var pendingSeekMillis: Long? = null
  private var seekRequestId = 0
  private var initialSeekRequestId: Int? = null
  private var closed = false
  private var playRequested = false
  private var observedPlayIntent = false
  private var retriedFreshSource = false
  private var historyPending = false
  private val QueuedEpisode.cacheKey: String
    get() = EpisodeByteStore.cacheKey(feedUrl = feedUrl, episodeId = episode.id)

  override fun onEnterScope(scope: Scope) {
    scope.launch(mainDispatcher) {
      try {
        if (closed) {
          return@launch
        }
        scope.launch(mainDispatcher) {
          val lastPlayed = lastPlayedEpisode.read()
          // An explicit play request can arrive while preferences are loading.
          if (state.value.episode == null) {
            restoredEpisodeId = lastPlayed
          }
          combine(
              queueRepository.episodes.filterNotNull(),
              progressRepository.queuedProgress.filterNotNull(),
            ) { episodes, progress ->
              episodes.map { episode ->
                QueueEntry(
                  episode = episode,
                  progress = progress[episode.episodeKey] ?: return@combine null,
                )
              }
            }
            .filterNotNull()
            .collect { updateQueue(it) }
        }
        scope.launch(mainDispatcher) {
          speedPreferences.state.collect { preferences ->
            if (!closed) {
              applySpeed(preferences)
            }
          }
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
    recordCurrentStart()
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
    pendingPlay = null
    val current = state.value
    val episode = current.episode ?: return
    if (source == null || current.isComplete || current.error != null) {
      val next = if (current.isComplete) queue.firstOrNull()?.episode else episode
      next?.let { play(it) }
      return
    }
    playRequested = !playRequested
    state.update { it.copy(playWhenReady = playRequested) }
    if (!playRequested) {
      recordCurrentStart()
      historyPending = false
      audioPlayer.value.pause()
    } else {
      historyPending = true
      retriedFreshSource = false
      audioPlayer.value.play()
    }
  }

  override fun play(episode: QueuedEpisode) {
    if (closed) {
      return
    }
    val key = episode.episodeKey
    val current = state.value
    // Play can already be requested while audio is buffering. Reloading would restart the source.
    if (
      current.episode?.episodeKey == key &&
        source != null &&
        !current.isComplete &&
        current.error == null
    ) {
      if (!playRequested) {
        togglePlayback()
      }
      return
    }
    // A direct play request can arrive before the queue collector sees this episode.
    val episodes = queueRepository.episodes.value.orEmpty()
    val selected = episodes.find { it.episodeKey == key }
    val progress = selected?.let { progressRepository.progress(it) }
    if (selected != null && progress != null) {
      playQueued(entry = QueueEntry(episode = selected, progress = progress), episodes = episodes)
      return
    }

    // Preserve the browser's user gesture before waiting for storage.
    audioPlayer.value.prepareForPlayback()
    pendingPlay = key
    if (selected == null) {
      // A later tap can retry a failed write. Saving twice still creates one queue entry.
      queueRepository.save(episode = episode, atFront = true)
    }
  }

  private fun playQueued(entry: QueueEntry, episodes: List<QueuedEpisode>) {
    pendingPlay = null
    if (state.value.isComplete) {
      played.clear()
    }
    played.remove(entry.episodeId)
    startQueuedEpisode(entry = entry, episodes = episodes)
  }

  override fun seekTo(positionMillis: Long) {
    val current = state.value
    if (closed || source == null || current.episode == null || current.error != null) {
      return
    }
    if (current.isComplete) {
      // Some transports retain play intent at the end and would resume on seek.
      audioPlayer.value.pause()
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
    // An estimate can be shorter than the delivered audio.
    val position = positionMillis.coerceIn(0, sourceDurationMillis ?: Long.MAX_VALUE)
    state.update { it.copy(requestedSeekPositionMillis = position, seekRequestId = seekRequestId) }
    return position
  }

  override fun setSpeed(speed: Float) {
    setShowSpeed(speed)
  }

  override fun useDefaultSpeed() {
    setShowSpeed(null)
  }

  private fun setShowSpeed(speed: Float?) {
    val episode = state.value.episode ?: return
    if (closed) {
      return
    }
    speedPreferences.setShowSpeed(feedUrl = episode.feedUrl, speed = speed)
    applySpeed(speedPreferences.state.value)
  }

  private fun applySpeed(preferences: PlaybackSpeedPreferences.State) {
    val previousSpeed = state.value.speed
    state.update { it.withSpeed(preferences) }
    if (source != null && previousSpeed != state.value.speed) {
      audioPlayer.value.setSpeed(state.value.speed)
    }
  }

  private fun updateQueue(entries: List<QueueEntry>) {
    if (closed) {
      return
    }
    val previous = queue
    queue = entries
    val changed =
      entries.size != previous.size ||
        entries.indices.any { !entries[it].sameEpisode(previous[it]) }
    if (changed && played.isNotEmpty()) {
      played.retainAll(entries.mapTo(mutableSetOf()) { it.episodeId })
    }
    val requested = pendingPlay?.let { key -> entries.find { it.episode.episodeKey == key } }
    if (requested != null) {
      playQueued(entry = requested, episodes = entries.map { it.episode })
      return
    }
    val restored = restoredEpisodeId?.let { id -> entries.find { it.episodeId == id } }
    restoredEpisodeId = restored?.episodeId
    // Checkpoint writes update the offsets but leave the queue selection alone.
    if (changed) {
      selectFromQueue(restored)
    }
  }

  private fun selectFromQueue(restored: QueueEntry?) {
    val snapshot = state.value
    val current = queue.find { it.episodeId == snapshot.localEpisodeId }
    val next = restored ?: queue.firstOrNull { it.episodeId !in played }
    when {
      // Reordering the displayed episode preserves its selection even before audio is loaded.
      current != null && (!snapshot.isComplete || next == null) -> {
        state.update {
          val duration =
            if (source == null) {
              current.episode.estimatedDurationMillis(it.seekablePositionMillis)
            } else {
              it.durationMillis
            }
          it.copy(
            title = current.episode.episode.title,
            durationMillis = duration,
            isDurationEstimated = sourceDurationMillis == null && duration > 0,
            episode = current.episode,
            upcomingEpisodes = upcoming(current),
            queuedEpisodes = queue.map { entry -> entry.episode },
          )
        }
        if (source == null && snapshot.episode != current.episode) {
          // A feed refresh can replace the enclosure while the same queue entry stays selected.
          prefetch(current.episode)
        }
      }
      current == null && playRequested && next != null -> startQueuedEpisode(next)
      next != null -> selectPaused(next)
      else -> {
        played.clear()
        selectPaused(queue.firstOrNull())
      }
    }
  }

  private fun updateAudioState(audio: AudioPlayer.State) {
    if (closed || source == null || audio.source != source) {
      return
    }
    val error =
      audio.error ?: if (audio.requiresFreshSource) "The episode changed during playback." else null
    if (acceptsAudioUpdate(audio, error)) {
      recordPlaybackStart(audio)
      if (retryWithFreshSource(audio)) {
        return
      }
      updatePlayIntent(audio)
      val ended = audio.hasEnded && error == null && !isSeekOutstanding(audio)
      if (ended && advanceEpisode()) {
        return
      }
      publishAudioState(audio = audio, error = error, ended = ended)
    }
    if (audio.isReady) {
      pendingSeekMillis?.let { applySeek(it) }
    }
  }

  /**
   * Keep the queue complete until a seek succeeds or fails. A rewind can clear the end flag
   * asynchronously.
   */
  private fun acceptsAudioUpdate(audio: AudioPlayer.State, error: String?): Boolean {
    val current = state.value
    if (!current.isComplete) {
      return true
    }
    val target = current.requestedSeekPositionMillis ?: return false
    return error != null ||
      (audio.appliedSeekRequestId == current.seekRequestId &&
        (!audio.hasEnded || target >= current.positionMillis))
  }

  private fun publishAudioState(audio: AudioPlayer.State, error: String?, ended: Boolean) {
    if (ended || error != null) {
      playRequested = false
      pendingSeekMillis = null
    }
    val outstanding = isSeekOutstanding(audio)
    val restoring = outstanding && initialSeekRequestId == seekRequestId
    val seekFinished = error != null || !outstanding
    // A decoder can temporarily lose its duration when it restarts after a seek.
    if (audio.durationMillis > 0) {
      sourceDurationMillis = audio.durationMillis
    } else if (ended && audio.positionMillis > 0) {
      sourceDurationMillis = audio.positionMillis
    }
    state.update {
      // Desktop can acknowledge a seek while it is still decoding toward the target.
      val confirmed = audio.decodedThroughMillis ?: if (outstanding) 0L else audio.positionMillis
      val seekable = maxOf(it.seekablePositionMillis, confirmed)
      val duration =
        sourceDurationMillis
          ?: it.episode.estimatedDurationMillis(
            knownPositionMillis = seekable,
            mediaEstimateMillis = audio.estimatedDurationMillis,
          )
      it.copy(
        positionMillis = if (restoring) it.positionMillis else audio.positionMillis,
        durationMillis = duration,
        isDurationEstimated = sourceDurationMillis == null && duration > 0,
        seekablePositionMillis = seekable,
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

  /** A synchronous command can arrive before the latest transport update reaches the collector. */
  private fun recordCurrentStart() {
    if (source != null && audioPlayer.isInitialized()) {
      recordPlaybackStart(audioPlayer.value.state.value)
    }
  }

  private fun recordPlaybackStart(audio: AudioPlayer.State) {
    if (
      !historyPending ||
        audio.source != source ||
        !audio.isPlaying ||
        audio.error != null ||
        audio.requiresFreshSource ||
        isSeekOutstanding(audio)
    ) {
      return
    }
    val episode = state.value.episode ?: return
    val episodeId = state.value.localEpisodeId ?: return
    historyPending = false
    historyRepository.record(episode = episode, episodeId = episodeId)
  }

  private fun retryWithFreshSource(audio: AudioPlayer.State): Boolean {
    if (!audio.requiresFreshSource || !playRequested || retriedFreshSource) {
      return false
    }
    val entry = queue.find { it.episodeId == state.value.localEpisodeId } ?: return false
    startQueuedEpisode(entry = entry, isFreshSourceRetry = true)
    return true
  }

  private fun advanceEpisode(): Boolean {
    val current = state.value.localEpisodeId ?: return true
    if (queue.none { it.episodeId == current }) {
      return true // The queue collector handles removal of the current episode.
    }
    played += current
    val next = queue.firstOrNull { it.episodeId !in played } ?: return false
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

  private fun startQueuedEpisode(
    entry: QueueEntry,
    isFreshSourceRetry: Boolean = false,
    episodes: List<QueuedEpisode> = queue.map { it.episode },
  ) {
    recordCurrentStart()
    if (!isFreshSourceRetry) {
      historyPending = true
    }
    restoredEpisodeId = null
    retriedFreshSource = isFreshSourceRetry
    pendingSeekMillis = null
    state.value =
      selection(entry = entry, isFreshSourceRetry = isFreshSourceRetry, episodes = episodes)
        .copy(playWhenReady = true)
    try {
      load(entry.episode)
    } catch (exception: Exception) {
      if (exception is CancellationException) {
        throw exception
      }
      source = null
      if (audioPlayer.isInitialized()) {
        audioPlayer.value.clear()
      }
      playRequested = false
      state.update {
        it.copy(playWhenReady = false, error = exception.message ?: "Playback failed")
      }
    }
  }

  private fun selectPaused(entry: QueueEntry?) {
    recordCurrentStart()
    historyPending = false
    val hadSource = source != null
    source = null
    pendingSeekMillis = null
    playRequested = false
    observedPlayIntent = false
    state.value = selection(entry)
    if (hadSource && audioPlayer.isInitialized()) {
      audioPlayer.value.clear()
    }
    prefetch(entry?.episode)
  }

  private fun prefetch(episode: QueuedEpisode?) {
    if (episode != null) {
      episodeByteStore.value.retainEpisode(
        cacheKey = episode.cacheKey,
        prefetchSource = episode.prefetchSource(),
      )
    } else if (episodeByteStore.isInitialized()) {
      episodeByteStore.value.retainEpisode(null)
    }
  }

  private fun QueuedEpisode.prefetchSource(): String? {
    val url = episode.enclosure.url
    if (
      !url.startsWith("https://", ignoreCase = true) &&
        !url.startsWith("http://", ignoreCase = true)
    ) {
      return null
    }
    return try {
      url.takeIf { audioSourceResolver.resolve(it) == it }
    } catch (exception: CancellationException) {
      throw exception
    } catch (_: Exception) {
      // Resolve again on Play, when a source failure belongs in the player state.
      null
    }
  }

  private fun selection(
    entry: QueueEntry?,
    isFreshSourceRetry: Boolean = false,
    episodes: List<QueuedEpisode> = queue.map { it.episode },
  ): Player.State {
    val episode = entry?.episode
    sourceDurationMillis = null
    val checkpoint = entry?.let { selected ->
      progressRepository.progress(selected.episode)?.takeIf { it.episodeId == selected.episodeId }
        ?: selected.progress
    }
    // A source retry continues playback even when the latest checkpoint is marked complete.
    val current = state.value
    val position =
      if (
        checkpoint != null &&
          (isFreshSourceRetry || !checkpoint.isCompleted) &&
          source != null &&
          current.localEpisodeId == checkpoint.episodeId &&
          current.isPositionConfirmed &&
          current.error == null &&
          !current.isComplete
      ) {
        current.positionMillis
      } else {
        checkpoint?.takeUnless { it.isCompleted }?.position?.inWholeMilliseconds ?: 0L
      }
    val duration = episode.estimatedDurationMillis(position)
    return Player.State(
        title = episode?.episode?.title,
        positionMillis = position,
        durationMillis = duration,
        isDurationEstimated = duration > 0,
        seekablePositionMillis = position,
        episode = episode,
        queuedEpisodes = episodes,
        localEpisodeId = entry?.episodeId,
        upcomingEpisodes = entry?.let { upcoming(it) }.orEmpty(),
        seekRequestId = seekRequestId,
      )
      .withSpeed(speedPreferences.state.value)
  }

  /** Prefer the delivered media's estimate while it covers all verified audio. */
  private fun QueuedEpisode?.estimatedDurationMillis(
    knownPositionMillis: Long,
    mediaEstimateMillis: Long? = null,
  ): Long {
    val minimum = knownPositionMillis.coerceAtLeast(1L)
    return mediaEstimateMillis?.takeIf { it >= minimum }
      ?: this?.episode?.duration?.inWholeMilliseconds?.takeIf { it >= minimum }
      ?: 0
  }

  private fun upcoming(current: QueueEntry): List<QueuedEpisode> = queue.mapNotNull {
    if (it.episodeId != current.episodeId && it.episodeId !in played) it.episode else null
  }

  private fun load(episode: QueuedEpisode) {
    val cacheKey = episode.cacheKey
    episodeByteStore.value.retainEpisode(cacheKey)
    val source = audioSourceResolver.resolve(episode.episode.enclosure.url)
    val position = state.value.positionMillis
    initialSeekRequestId = ifOrNull(position > 0 || this.source == source) { ++seekRequestId }
    initialSeekRequestId?.let { id ->
      state.update { it.copy(requestedSeekPositionMillis = position, seekRequestId = id) }
    }
    this.source = source
    observedPlayIntent = false
    playRequested = true
    val audio = audioPlayer.value
    if (source == episode.episode.enclosure.url) {
      audio.loadEpisode(source = source, cacheKey = cacheKey)
    } else {
      audio.load(source)
    }
    initialSeekRequestId?.let { id ->
      audio.seekTo(positionMillis = position, requestId = id)
    }
    audio.setSpeed(state.value.speed)
    audioStarted.complete(audio)
    audio.play()
  }
}
