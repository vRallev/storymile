package software.ralf.storymile.player

import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import software.ralf.app.platform.inject.metro.ContributesScoped
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.Scoped
import software.ralf.app.platform.scope.coroutine.MainCoroutineDispatcher
import software.ralf.app.platform.scope.coroutine.launch
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.podcast.EpisodeProgress
import software.ralf.storymile.podcast.EpisodeProgressRepository
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.LocalEpisodeId
import software.ralf.storymile.podcast.QueueRepository
import software.ralf.storymile.podcast.progress
import software.ralf.storymile.user.UserScope
import software.ralf.storymile.util.StateWithUpdates

@SingleIn(UserScope::class)
@ContributesScoped(UserScope::class)
class PlayerImpl(
  private val audioPlayer: Lazy<AudioPlayer>,
  private val queueRepository: QueueRepository,
  private val progressRepository: EpisodeProgressRepository,
  private val lastPlayedEpisode: LastPlayedEpisode,
  private val audioSourceResolver: AudioSourceResolver,
  private val episodeByteStore: Lazy<EpisodeByteStore>,
  private val playbackPreferences: PlaybackPreferences,
  @MainCoroutineDispatcher private val mainDispatcher: CoroutineDispatcher,
  private val resumeRewind: ResumeRewind,
) : Player, Scoped {
  private val publisher = StateWithUpdates(Player.State())
  override val state: StateFlow<Player.State> = publisher.state
  override val updates: Flow<Player.State> = publisher.updates

  private val audioStarted = CompletableDeferred<AudioPlayer>()
  // A queue write can still be pending when the next episode ends.
  private val pendingRemovals = mutableSetOf<EpisodeKey>()

  /**
   * Episode chosen while the queue, progress, or preferences are loading. [updateQueue] starts only
   * the latest selection.
   */
  private var pendingPlay: EpisodeSnapshot? = null

  private var queue = emptyList<QueueEntry>()
  private var restoredEpisodeId: LocalEpisodeId? = null
  private var source: String? = null
  private var sourceDurationMillis: Long? = null
  private var pendingSeekMillis: Long? = null
  private var seekRequestId = 0
  private var initialSeekRequestId: Int? = null
  private var closed = false
  private var playRequested = false
  private var pausesAtEndOfEpisode = false
  private var observedPlayIntent = false
  private var retriedFreshSource = false
  private val EpisodeSnapshot.cacheKey: String
    get() = EpisodeByteStore.cacheKey(feedUrl = feedUrl, episodeId = episode.id)

  override fun onEnterScope(scope: Scope) {
    scope.launch(mainDispatcher) {
      try {
        if (closed) {
          return@launch
        }
        scope.launch(mainDispatcher) {
          val lastPlayed = lastPlayedEpisode.read()
          // A saved position needs the profile's rewind setting before the first Play.
          playbackPreferences.state.first { it.isRewindOnResumeReady }
          // An explicit play request can arrive while preferences are loading.
          if (state.value.episode == null) {
            restoredEpisodeId = lastPlayed
          }
          combine(
              queueRepository.episodes.filterNotNull(),
              progressRepository.queuedProgress.filterNotNull(),
            ) { episodes, progress ->
              loadedQueue(episodes = episodes, progress = progress)
            }
            .filterNotNull()
            .collect { updateQueue(it) }
        }
        scope.launch(mainDispatcher) {
          playbackPreferences.state.collect { preferences ->
            if (!closed) {
              applyPreferences(preferences)
            }
          }
        }
        audioStarted.await().state.collect { updateAudioState(it) }
      } catch (exception: Throwable) {
        if (exception is CancellationException) {
          throw exception
        }
        pendingSeekMillis = null
        publisher.update {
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
    publisher.update {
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
    if (source == null || current.error != null) {
      play(episode)
      return
    }
    if (playRequested) {
      pause()
      return
    }
    publishCurrentPlayback()
    playRequested = true
    publisher.update { it.copy(playWhenReady = true) }
    retriedFreshSource = false
    val paused = state.value
    val target = paused.resumePositionMillis()
    if (target != paused.positionMillis) {
      seekTo(target)
    }
    audioPlayer.value.play()
    // A synchronous pause and resume can return to the last observed audio state before
    // the collector runs. Publish it now so the controls do not stay paused.
    publishCurrentPlayback()
  }

  override fun pause() {
    // A pending Play can still be waiting for a queue write or the saved position.
    pendingPlay = null
    if (closed || source == null) {
      return
    }
    // External controls can resume audio before the player observes the change.
    val audio = audioPlayer.value.state.value
    if (!playRequested && !audio.isPlaying && !audio.playWhenReady) {
      return
    }
    publishCurrentPlayback()
    playRequested = false
    publisher.update { it.copy(playWhenReady = false) }
    resumeRewind.pause(state.value.localEpisodeId)
    audioPlayer.value.pause()
    // A synchronous pause can restore the last observed transport state before collection.
    publishCurrentPlayback()
  }

  override fun setPauseAtEndOfEpisode(enabled: Boolean) {
    pausesAtEndOfEpisode = enabled && !closed && state.value.episode != null
  }

  override fun play(episode: EpisodeSnapshot) {
    if (closed) {
      return
    }
    val key = episode.episodeKey
    val current = state.value
    // Play can already be requested while audio is buffering. Reloading would restart the source.
    if (current.episode?.episodeKey == key && source != null && current.error == null) {
      if (!playRequested) {
        togglePlayback()
      }
      return
    }
    pendingPlay = episode
    // A direct request can arrive before the collector sees the episode or its new queue position.
    val episodes = queueRepository.episodes.value.orEmpty()
    val queued = episodes.any { it.episodeKey == key }
    val progress = progressRepository.queuedProgress.value
    if (
      queued &&
        key !in pendingRemovals &&
        progress != null &&
        playbackPreferences.state.value.isRewindOnResumeReady
    ) {
      loadedQueue(episodes = episodes, progress = progress)?.let {
        updateQueue(it)
        return
      }
    }

    // Preserve the browser's user gesture before waiting for storage.
    audioPlayer.value.prepareForPlayback()
    if (key in pendingRemovals) {
      // Retry a failed removal. Wait for its queue update before adding the episode back.
      queueRepository.remove(episode, QueueRepository.RemovalReason.PLAYBACK_FINISHED)
    } else if (!queued) {
      // A later tap can retry a failed write. Saving twice still creates one queue entry.
      queueRepository.save(episode = episode, atFront = true)
    }
  }

  override fun seekTo(positionMillis: Long) {
    val current = state.value
    if (closed || current.episode == null || current.error != null) {
      return
    }
    publishCurrentPlayback()
    if (!playRequested && source != null) {
      // A chapter selected during a long pause starts a new pause at the chosen position.
      // Otherwise Play could rewind into the previous chapter once the seek is confirmed.
      resumeRewind.pause(current.localEpisodeId)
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
    publisher.update {
      it.copy(requestedSeekPositionMillis = position, seekRequestId = seekRequestId)
    }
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
    playbackPreferences.setShowSpeed(feedUrl = episode.feedUrl, speed = speed)
    applyPreferences(playbackPreferences.state.value)
  }

  private fun applyPreferences(preferences: PlaybackPreferences.State) {
    val previousSpeed = state.value.speed
    publisher.update { it.withPreferences(preferences) }
    if (source != null && previousSpeed != state.value.speed) {
      audioPlayer.value.setSpeed(state.value.speed)
    }
  }

  /** Wait for matching progress when the queue and its checkpoints arrive separately. */
  private fun loadedQueue(
    episodes: List<EpisodeSnapshot>,
    progress: Map<EpisodeKey, EpisodeProgress>,
  ): List<QueueEntry>? = episodes.mapIndexed { index, episode ->
    val checkpoint = progress[episode.episodeKey] ?: return null
    // A playback checkpoint usually changes only one entry.
    val previous = queue.getOrNull(index)
    if (previous != null && previous.episode === episode && previous.progress == checkpoint) {
      previous
    } else {
      QueueEntry(episode = episode, progress = checkpoint)
    }
  }

  private fun updateQueue(stored: List<QueueEntry>) {
    if (closed) {
      return
    }
    val entries = remainingQueue(stored)
    val previous = queue
    queue = entries
    val changed =
      entries.size != previous.size ||
        entries.indices.any { !entries[it].sameEpisode(previous[it]) }
    val requested =
      pendingPlay?.episodeKey?.let { key -> entries.find { it.episode.episodeKey == key } }
    if (requested != null) {
      pendingPlay = null
      startQueuedEpisode(requested)
      return
    }
    val restored = restoredEpisodeId?.let { id -> entries.find { it.episodeId == id } }
    restoredEpisodeId = restored?.episodeId
    // Checkpoint writes update the offsets but leave the queue selection alone.
    if (changed) {
      selectFromQueue(restored)
    }
  }

  /** Keep finished rows out of playback while the repository saves removals. */
  private fun remainingQueue(stored: List<QueueEntry>): List<QueueEntry> {
    if (pendingRemovals.isEmpty()) {
      return stored
    }
    val keys = stored.mapTo(mutableSetOf()) { it.episode.episodeKey }
    val replay = pendingPlay
    if (replay != null && replay.episodeKey in pendingRemovals && replay.episodeKey !in keys) {
      // An immediate remove and insert can produce identical snapshots and hide the replay.
      queueRepository.save(episode = replay, atFront = true)
    }
    pendingRemovals.retainAll(keys)
    return stored.filterNot { it.episode.episodeKey in pendingRemovals }
  }

  private fun selectFromQueue(restored: QueueEntry?) {
    val snapshot = state.value
    val current = queue.find { it.episodeId == snapshot.localEpisodeId }
    val next = restored ?: queue.firstOrNull()
    when {
      // Reordering the displayed episode preserves its selection even before audio is loaded.
      current != null -> {
        publisher.update {
          val duration =
            if (source == null) {
              current.episode.estimatedDurationMillis(it.seekablePositionMillis)
            } else {
              it.durationMillis
            }
          it.copy(
            durationMillis = duration,
            isDurationEstimated = sourceDurationMillis == null && duration > 0,
            episode = current.episode,
            queuedEpisodes = queue.map { entry -> entry.episode },
          )
        }
        if (source == null && snapshot.episode != current.episode) {
          // A feed refresh can replace the enclosure while the same queue entry stays selected.
          prefetch(current.episode)
        }
      }
      playRequested && next != null -> startQueuedEpisode(next)
      else -> selectPaused(next)
    }
  }

  private fun updateAudioState(audio: AudioPlayer.State) {
    if (closed || source == null || audio.source != source) {
      return
    }
    val error =
      audio.error ?: if (audio.requiresFreshSource) "The episode changed during playback." else null
    if (retryWithFreshSource(audio)) {
      return
    }
    updatePlayIntent(audio)
    val ended = audio.hasEnded && error == null && !isSeekOutstanding(audio)
    // Decide before publishing completion. Observers may run after the next row starts.
    val autoplay = playRequested && !pausesAtEndOfEpisode
    publishAudioState(audio = audio, error = error, ended = ended)
    if (ended) {
      advanceEpisode(autoplay)
      return
    }
    if (audio.isReady) {
      pendingSeekMillis?.let { applySeek(it) }
    }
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
    publisher.update {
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

  /** Publish the outgoing transport snapshot before a command can replace it in the state flow. */
  private fun publishCurrentPlayback() {
    val current = state.value
    if (source == null || current.isComplete || current.error != null) {
      return
    }
    val audio = audioPlayer.value.state.value
    if (
      audio.source == source && audio.error == null && !audio.hasEnded && !audio.requiresFreshSource
    ) {
      publishAudioState(audio = audio, error = null, ended = false)
    }
  }

  private fun isSeekOutstanding(audio: AudioPlayer.State): Boolean =
    state.value.requestedSeekPositionMillis != null && audio.appliedSeekRequestId != seekRequestId

  private fun retryWithFreshSource(audio: AudioPlayer.State): Boolean {
    if (!audio.requiresFreshSource || !playRequested || retriedFreshSource) {
      return false
    }
    val entry = queue.find { it.episodeId == state.value.localEpisodeId } ?: return false
    startQueuedEpisode(entry = entry, isFreshSourceRetry = true)
    return true
  }

  private fun advanceEpisode(autoplay: Boolean) {
    val snapshot = state.value
    val current = snapshot.episode ?: return
    val index = queue.indexOfFirst { it.episodeId == snapshot.localEpisodeId }
    pendingRemovals += current.episodeKey
    queue = queue.filterNot { it.episodeId == snapshot.localEpisodeId }
    queueRepository.remove(current, QueueRepository.RemovalReason.PLAYBACK_FINISHED)

    // The next row takes the finished row's index. Only the last row wraps to the front.
    val next = queue.getOrNull(index) ?: queue.firstOrNull()
    if (autoplay && next != null) {
      startQueuedEpisode(next)
    } else {
      selectPaused(entry = next, isComplete = next == null)
    }
  }

  private fun updatePlayIntent(audio: AudioPlayer.State) {
    if (observedPlayIntent && !audio.isPlaying && !audio.playWhenReady && !audio.hasEnded) {
      // A native pause can arrive without a toggle. A delayed pause acknowledgement must
      // not restart the timer, and buffering retains play intent.
      if (playRequested && audio.error == null && !audio.requiresFreshSource) {
        resumeRewind.pause(state.value.localEpisodeId)
      }
      playRequested = false
    }
    observedPlayIntent = audio.playWhenReady || audio.isPlaying
  }

  private fun Player.State.resumePositionMillis(): Long =
    resumeRewind.positionMillis(
      state = this,
      rewindSeconds = playbackPreferences.state.value.rewindOnResumeSeconds,
    )

  private fun startQueuedEpisode(
    entry: QueueEntry,
    isFreshSourceRetry: Boolean = false,
  ) {
    publishCurrentPlayback()
    val current = state.value
    if (current.localEpisodeId != entry.episodeId) {
      pausesAtEndOfEpisode = false
      resumeRewind.switchFrom(current)
    }
    restoredEpisodeId = null
    retriedFreshSource = isFreshSourceRetry
    // A chapter selected before Play overrides this episode's checkpoint. Keep the checkpoint
    // as the confirmed position until the transport acknowledges the request.
    val pausedSeek =
      current.requestedSeekPositionMillis?.takeIf {
        source == null && current.localEpisodeId == entry.episodeId && current.error == null
      }
    pendingSeekMillis = null
    val selected =
      selection(entry = entry, isFreshSourceRetry = isFreshSourceRetry)
        .copy(requestedSeekPositionMillis = pausedSeek)
    // Reopening failed audio continues the same playback attempt.
    val retry =
      isFreshSourceRetry || (current.localEpisodeId == entry.episodeId && current.error != null)
    val position = if (retry) selected.positionMillis else selected.resumePositionMillis()
    publisher.update { selected.copy(playWhenReady = true, positionMillis = position) }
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
      publisher.update {
        it.copy(playWhenReady = false, error = exception.message ?: "Playback failed")
      }
    }
  }

  private fun selectPaused(entry: QueueEntry?, isComplete: Boolean = false) {
    publishCurrentPlayback()
    val hadSource = source != null
    source = null
    pendingSeekMillis = null
    playRequested = false
    pausesAtEndOfEpisode = false
    observedPlayIntent = false
    publisher.update { selection(entry).copy(isComplete = isComplete) }
    if (hadSource && audioPlayer.isInitialized()) {
      audioPlayer.value.clear()
    }
    prefetch(entry?.episode)
  }

  private fun prefetch(episode: EpisodeSnapshot?) {
    if (episode != null) {
      episodeByteStore.value.retainEpisode(
        cacheKey = episode.cacheKey,
        episode = episode.episodeKey,
        prefetchSource = episode.prefetchSource(),
      )
    } else if (episodeByteStore.isInitialized()) {
      episodeByteStore.value.retainEpisode(null)
    }
  }

  private fun EpisodeSnapshot.prefetchSource(): String? {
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
        checkpoint?.let { resumeRewind.switchedPositionMillis(it.episodeId) }
          ?: checkpoint?.takeUnless { it.isCompleted }?.position?.inWholeMilliseconds
          ?: 0L
      }
    val duration = episode.estimatedDurationMillis(position)
    return Player.State(
        positionMillis = position,
        durationMillis = duration,
        isDurationEstimated = duration > 0,
        seekablePositionMillis = position,
        episode = episode,
        queuedEpisodes = queue.map { it.episode },
        localEpisodeId = entry?.episodeId,
        seekRequestId = seekRequestId,
      )
      .withPreferences(playbackPreferences.state.value)
  }

  /** Prefer the delivered media's estimate while it covers all verified audio. */
  private fun EpisodeSnapshot?.estimatedDurationMillis(
    knownPositionMillis: Long,
    mediaEstimateMillis: Long? = null,
  ): Long {
    val minimum = knownPositionMillis.coerceAtLeast(1L)
    return mediaEstimateMillis?.takeIf { it >= minimum }
      ?: this?.episode?.duration?.inWholeMilliseconds?.takeIf { it >= minimum }
      ?: 0
  }

  private fun load(episode: EpisodeSnapshot) {
    val cacheKey = episode.cacheKey
    episodeByteStore.value.retainEpisode(cacheKey = cacheKey, episode = episode.episodeKey)
    val source = audioSourceResolver.resolve(episode.episode.enclosure.url)
    val current = state.value
    val position = current.requestedSeekPositionMillis ?: current.positionMillis
    initialSeekRequestId =
      when {
        current.requestedSeekPositionMillis != null -> seekRequestId
        position > 0 || this.source == source -> ++seekRequestId
        else -> null
      }
    initialSeekRequestId?.let { id ->
      publisher.update { it.copy(requestedSeekPositionMillis = position, seekRequestId = id) }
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
