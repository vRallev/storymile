package software.ralf.storymile.player

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.nio.ByteBuffer
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import software.ralf.storymile.user.UserScope
import sonic.Sonic

@SingleIn(UserScope::class)
@ContributesBinding(UserScope::class)
class DesktopAudioPlayer
internal constructor(
  coroutineScope: CoroutineScope,
  private val decode: suspend (String) -> PcmAudio,
  private val createOutput: () -> AudioOutput,
  private val openEpisode: ((String, String) -> EpisodeBytes)? = null,
) : AudioPlayer() {
  override val state: StateFlow<State>
    field = MutableStateFlow(State())

  private val commands = Channel<Command>(Channel.UNLIMITED) { it.release() }
  private var generation = 0L
  private var preparation: Job? = null
  private var episode: ManagedEpisode? = null
  private var seekMap: Mp3SeekMap? = null
  private var cachedSeekMap: Mp3SeekMap? = null
  private var cacheSeekScan: Job? = null
  private var cacheSeekScanned = false
  private var pendingCachedSeek: Long? = null
  private var seekPoint: Mp3SeekPoint? = null
  private var session: Session? = null
  private var playRequested = false
  private var speed = 1f
  private val job =
    coroutineScope
      .launch {
        try {
          while (isActive) {
            val command = nextCommand()
            if (!isActive) {
              command?.release()
              break
            }
            try {
              if (command != null) {
                handle(command, this)
              }
              while (true) {
                ensureActive()
                val next = commands.tryReceive().getOrNull() ?: break
                handle(next, this)
              }
              ensureActive()
              if (playRequested) {
                session?.render()
              }
            } catch (exception: Throwable) {
              if (exception is CancellationException) {
                throw exception
              }
              fail(exception)
            }
          }
        } finally {
          try {
            releaseSource()
          } finally {
            commands.cancel()
            state.update { it.copy(isPlaying = false, playWhenReady = false) }
          }
        }
      }
      .also { job ->
        // Also release commands if cancellation prevented the worker from starting.
        job.invokeOnCompletion { commands.cancel() }
      }

  @Inject
  constructor(
    @ForScope(UserScope::class) coroutineScope: CoroutineScope,
    episodeByteStore: EpisodeByteStore,
  ) : this(
    coroutineScope = coroutineScope,
    decode = { Mp3Decoder.decode(it) },
    createOutput = { JavaSoundOutput() },
    openEpisode = { source, cacheKey ->
      episodeByteStore.open(source = source, cacheKey = cacheKey)
    },
  )

  override fun load(source: String) {
    send { Command.SetSource(source) }
  }

  override fun loadEpisode(source: String, cacheKey: String) {
    send {
      val isRemote =
        source.startsWith("http://", ignoreCase = true) ||
          source.startsWith("https://", ignoreCase = true)
      val episode = if (isRemote) openEpisode?.invoke(source, cacheKey) else null
      Command.SetSource(source = source, episode = episode)
    }
  }

  override fun clear() {
    send { Command.SetSource(null) }
  }

  override fun play() {
    send { Command.Play }
  }

  override fun pause() {
    send { Command.Pause }
  }

  override fun seekTo(positionMillis: Long, requestId: Int) {
    send { Command.Seek(positionMillis = positionMillis.coerceAtLeast(0), requestId = requestId) }
  }

  override fun setSpeed(speed: Float) {
    require(speed.isFinite() && speed > 0) { "Playback speed must be positive." }
    send { Command.Speed(speed) }
  }

  override fun close() {
    job.cancel()
  }

  private inline fun send(createCommand: () -> Command) {
    if (!job.isActive) {
      return
    }
    val command = createCommand()
    if (commands.trySend(command).isFailure) {
      command.release()
    }
  }

  @OptIn(ExperimentalCoroutinesApi::class)
  private suspend fun nextCommand(): Command? {
    if (!playRequested || session == null) {
      return commands.receive()
    }
    return select {
      commands.onReceive { it }
      onTimeout(10) { null }
    }
  }

  private fun handle(command: Command, coroutineScope: CoroutineScope) {
    when (command) {
      is Command.SetSource -> prepare(command, coroutineScope)
      is Command.Prepared -> prepared(command = command, coroutineScope = coroutineScope)
      is Command.CacheScanned -> cacheScanned(command = command, coroutineScope = coroutineScope)
      is Command.Completed -> completed(command)
      is Command.Failed -> {
        if (command.generation == generation) {
          fail(command.exception)
        }
      }
      Command.Play -> requestPlayback()
      Command.Pause -> {
        playRequested = false
        session?.let { it.reset(it.positionMillis()) }
        state.update { it.copy(isPlaying = false, playWhenReady = false) }
      }
      is Command.Seek -> {
        seek(positionMillis = command.positionMillis, coroutineScope = coroutineScope)
        state.update { it.copy(appliedSeekRequestId = command.requestId) }
      }
      is Command.Speed -> {
        val position = session?.positionMillis() ?: state.value.positionMillis
        speed = command.speed
        session?.reset(position)
      }
    }
  }

  private fun prepare(command: Command.SetSource, coroutineScope: CoroutineScope) {
    val source = command.source
    try {
      releaseSource()
      state.value =
        if (source == null) State() else State(source = source, decodedThroughMillis = 0)
    } catch (failure: Throwable) {
      command.release()
      throw failure
    }
    if (source == null) {
      return
    }
    episode = command.episode?.let { ManagedEpisode(it) }
    launchDecoder(source = source, coroutineScope = coroutineScope)
  }

  private fun launchDecoder(source: String, coroutineScope: CoroutineScope) {
    val requestedGeneration = generation
    val managed = episode
    val map = seekMap
    val point = seekPoint
    preparation = coroutineScope.launch {
      try {
        if (managed == null) {
          val audio = decode(source)
          if (
            !isActive || commands.trySend(Command.Prepared(requestedGeneration, audio)).isFailure
          ) {
            audio.close()
          }
        } else {
          managed.decoder.withLock {
            decodeEpisode(
              episode = managed,
              map = map,
              point = point,
              requestedGeneration = requestedGeneration,
            )
          }
        }
      } catch (exception: Throwable) {
        if (exception is CancellationException) {
          throw exception
        }
        commands.send(Command.Failed(requestedGeneration, exception))
      }
    }
  }

  private suspend fun decodeEpisode(
    episode: ManagedEpisode,
    map: Mp3SeekMap?,
    point: Mp3SeekPoint?,
    requestedGeneration: Long,
  ) {
    val coroutineContext = currentCoroutineContext()
    var published = false
    try {
      Mp3Decoder.decode(
        episode = episode.bytes,
        seekMap = map,
        seekPoint = point,
      ) { audio ->
        coroutineContext.ensureActive()
        publishDecodedAudio(generation = requestedGeneration, audio = audio)
        published = true
      }
    } catch (failure: Exception) {
      if (
        failure is CancellationException ||
          failure is EpisodeRepresentationChangedException ||
          point == null ||
          published
      ) {
        throw failure
      }
      Mp3Decoder.decode(
        episode = episode.bytes,
        seekMap = map,
      ) { audio ->
        coroutineContext.ensureActive()
        publishDecodedAudio(generation = requestedGeneration, audio = audio, rangeFailed = true)
      }
    }
    commands.trySend(Command.Completed(requestedGeneration))
  }

  private fun publishDecodedAudio(generation: Long, audio: PcmAudio, rangeFailed: Boolean = false) {
    if (
      commands
        .trySend(
          Command.Prepared(generation = generation, audio = audio, rangeFailed = rangeFailed),
        )
        .isFailure
    ) {
      throw CancellationException("Audio player is closed.")
    }
  }

  private fun releaseSource() {
    val previousEpisode = episode
    episode = null
    seekMap = null
    cachedSeekMap = null
    cacheSeekScan?.cancel()
    cacheSeekScan = null
    cacheSeekScanned = false
    pendingCachedSeek = null
    seekPoint = null
    playRequested = false
    try {
      releaseDecoder()
    } finally {
      previousEpisode?.bytes?.close()
    }
  }

  private fun releaseDecoder() {
    generation++
    preparation?.cancel()
    preparation = null
    val previous = session
    session = null
    previous?.close()
  }

  private fun prepared(command: Command.Prepared, coroutineScope: CoroutineScope) {
    if (command.generation != generation) {
      command.release()
      return
    }
    if (command.rangeFailed) {
      seekMap = null
      cachedSeekMap = null
      seekPoint = null
    } else {
      seekMap = command.audio.seekMap
    }
    session = Session(command.audio)
    seek(positionMillis = state.value.positionMillis, coroutineScope = coroutineScope)
    state.update {
      it.copy(
        durationMillis = command.audio.durationMillis,
        estimatedDurationMillis = command.audio.estimatedDurationMillis,
        decodedThroughMillis = it.verifiedThrough(command.audio.decodedThroughMillis),
        isReady = true,
      )
    }
  }

  private fun completed(command: Command.Completed) {
    if (command.generation != generation) {
      return
    }
    val current = session ?: return
    val duration = current.audio.durationMillis
    state.update {
      it.copy(
        durationMillis = duration,
        estimatedDurationMillis = null,
        decodedThroughMillis = it.verifiedThrough(current.audio.decodedThroughMillis),
      )
    }
    if (state.value.positionMillis > duration) {
      current.reset(duration)
    }
  }

  private fun requestPlayback() {
    if (state.value.source != null && state.value.error == null && !state.value.hasEnded) {
      playRequested = true
      state.update { it.copy(playWhenReady = true) }
    }
  }

  private fun seek(positionMillis: Long, coroutineScope: CoroutineScope) {
    val current = session
    pendingCachedSeek = null
    if (current?.canReach(positionMillis) != true) {
      if (restartAt(positionMillis = positionMillis, coroutineScope = coroutineScope)) {
        return
      }
      if (current != null && seekMap == null) {
        scanCacheForSeek(positionMillis = positionMillis, coroutineScope = coroutineScope)
      }
    }
    if (current == null) {
      state.update { it.copy(positionMillis = positionMillis, hasEnded = false) }
    } else {
      current.reset(positionMillis)
      state.update { it.copy(hasEnded = false) }
    }
  }

  private fun restartAt(positionMillis: Long, coroutineScope: CoroutineScope): Boolean {
    val source = state.value.source ?: return false
    val map = seekMap ?: cachedSeekMap ?: return false
    // The cached index may cover only a prefix. Keep the requested position beyond it.
    val position = seekMap?.let { positionMillis.coerceAtMost(it.durationMillis) } ?: positionMillis
    val point =
      map.seekPoint(position)?.takeIf { it.byteOffset > 0 && it.positionMillis <= position }
    if (point == seekPoint) {
      return false
    }
    releaseDecoder()
    seekPoint = point
    state.update {
      it.copy(
        positionMillis = position,
        isPlaying = false,
        playWhenReady = playRequested,
        hasEnded = false,
      )
    }
    launchDecoder(source = source, coroutineScope = coroutineScope)
    return true
  }

  private fun scanCacheForSeek(positionMillis: Long, coroutineScope: CoroutineScope) {
    val managed = episode ?: return
    if (cacheSeekScanned) {
      return
    }
    pendingCachedSeek = positionMillis
    if (cacheSeekScan == null) {
      cacheSeekScan = coroutineScope.launch {
        val map =
          try {
            managed.bytes.cachedPrefix()?.let { prefix ->
              try {
                val length = checkNotNull(prefix.info().length)
                Mp3SeekMap.scan(episode = prefix, length = length)
              } finally {
                prefix.close()
              }
            }
          } catch (failure: CancellationException) {
            throw failure
          } catch (_: Exception) {
            null
          }
        commands.send(Command.CacheScanned(episode = managed, map = map))
      }
    }
  }

  private fun cacheScanned(command: Command.CacheScanned, coroutineScope: CoroutineScope) {
    if (episode !== command.episode) {
      return
    }
    cacheSeekScan = null
    cacheSeekScanned = true
    cachedSeekMap = command.map
    command.map?.let { map ->
      // A cache scan counts complete frames even when more audio is still downloading.
      state.update { it.copy(decodedThroughMillis = it.verifiedThrough(map.durationMillis)) }
    }
    val position = pendingCachedSeek ?: return
    pendingCachedSeek = null
    if (session?.canReach(position) != true) {
      restartAt(positionMillis = position, coroutineScope = coroutineScope)
    }
  }

  private fun fail(exception: Throwable) {
    releaseSource()
    state.update {
      it.copy(
        isPlaying = false,
        playWhenReady = false,
        isReady = false,
        error = exception.message ?: "Audio playback failed.",
        requiresFreshSource = exception is EpisodeRepresentationChangedException,
      )
    }
  }

  /** Seeking backward starts another decoder while the previous frames remain verified. */
  private fun State.verifiedThrough(positionMillis: Long): Long =
    maxOf(decodedThroughMillis ?: 0, positionMillis)

  private inner class Session(val audio: PcmAudio) {
    private var output: AudioOutput? = null
    private var sonic = Sonic(audio.sampleRate, audio.channels)
    private var segmentPositionMillis = 0L
    private var segmentOutputFrame = 0L
    private var inputFrame = 0
    private var writtenFrames = 0L
    private var inputEnded = false
    private val frameBytes = audio.channels * Short.SIZE_BYTES
    private val input = ByteBuffer.allocate(1_024 * frameBytes)
    private val pending = ByteArray(2_048 * frameBytes)
    private var pendingSize = 0
    private var pendingOffset = 0

    fun positionMillis(): Long {
      val consumed = (output?.playedFrames ?: 0) - segmentOutputFrame
      val position = segmentPositionMillis + (consumed * speed * 1_000 / audio.sampleRate).toLong()
      return clampPosition(position)
    }

    fun canReach(positionMillis: Long): Boolean {
      val frame = frameAt(positionMillis)
      return frame >= audio.startFrame &&
        (audio.isComplete || frame.toLong() <= audio.frameCount.toLong() + audio.sampleRate * 3L)
    }

    fun reset(positionMillis: Long) {
      output?.stop()
      output?.flush()
      segmentPositionMillis = clampPosition(positionMillis)
      segmentOutputFrame = output?.playedFrames ?: 0
      inputFrame = frameAt(segmentPositionMillis).coerceAtLeast(audio.startFrame)
      audio.requestFrames(inputFrame)
      writtenFrames = 0
      inputEnded = false
      pendingSize = 0
      pendingOffset = 0
      sonic =
        Sonic(audio.sampleRate, audio.channels).apply { setSpeed(this@DesktopAudioPlayer.speed) }
      state.update { it.copy(positionMillis = segmentPositionMillis) }
    }

    fun render() {
      val device =
        output
          ?: createOutput().also {
            output = it
            it.open(audio)
            segmentOutputFrame = it.playedFrames
          }
      device.start()
      audio.requestFrames(inputFrame)
      for (attempt in 0 until 8) {
        val available = device.availableBytes / frameBytes * frameBytes
        if (available > 0 && pendingOffset == pendingSize) {
          pendingSize = nextSamples()
          pendingOffset = 0
        }
        val count = min(available, pendingSize - pendingOffset)
        if (count == 0) {
          break
        }
        val written = device.write(pending, pendingOffset, count)
        pendingOffset += written
        writtenFrames += written / frameBytes
      }
      val consumedFrames = device.playedFrames - segmentOutputFrame
      val hasEnded =
        inputEnded &&
          pendingOffset == pendingSize &&
          sonic.samplesAvailable() == 0 &&
          consumedFrames >= writtenFrames
      if (hasEnded) {
        playRequested = false
        device.stop()
      }
      state.update {
        it.copy(
          positionMillis = if (hasEnded) audio.durationMillis else positionMillis(),
          durationMillis = audio.durationMillis,
          estimatedDurationMillis = audio.estimatedDurationMillis,
          decodedThroughMillis = it.verifiedThrough(audio.decodedThroughMillis),
          isPlaying = consumedFrames < writtenFrames,
          playWhenReady = !hasEnded,
          hasEnded = hasEnded,
        )
      }
    }

    private fun nextSamples(): Int {
      while (sonic.samplesAvailable() == 0 && !inputEnded) {
        val complete = audio.isComplete
        val availableFrames = audio.frameCount
        val frames = min(input.capacity() / frameBytes, availableFrames - inputFrame)
        if (frames > 0) {
          input.clear().limit(frames * frameBytes)
          audio.readFrames(startFrame = inputFrame, destination = input)
          sonic.writeBytesToStream(input.array(), input.position())
          inputFrame += frames
        }
        if (complete && inputFrame >= availableFrames) {
          sonic.flushStream()
          inputEnded = true
        }
        if (frames <= 0) {
          break
        }
      }
      return sonic.readBytesFromStream(pending, pending.size)
    }

    private fun frameAt(positionMillis: Long): Int {
      val maximumPosition = Int.MAX_VALUE * 1_000L / audio.sampleRate
      return (positionMillis.coerceAtMost(maximumPosition) * audio.sampleRate / 1_000).toInt()
    }

    private fun clampPosition(positionMillis: Long): Long =
      if (audio.isComplete) positionMillis.coerceAtMost(audio.durationMillis) else positionMillis

    fun close() {
      try {
        output?.close()
      } finally {
        output = null
        audio.close()
      }
    }
  }

  private class ManagedEpisode(episode: EpisodeBytes) {
    val bytes = EstimatingEpisodeBytes(episode)
    val decoder = Mutex()
  }

  private sealed interface Command {
    fun release() {
      when (this) {
        is SetSource -> episode?.close()
        is Prepared -> audio.close()
        else -> Unit
      }
    }

    data class SetSource(val source: String?, val episode: EpisodeBytes? = null) : Command

    data class Prepared(
      val generation: Long,
      val audio: PcmAudio,
      val rangeFailed: Boolean = false,
    ) : Command

    data class CacheScanned(val episode: ManagedEpisode, val map: Mp3SeekMap?) : Command

    data class Completed(val generation: Long) : Command

    data class Failed(val generation: Long, val exception: Throwable) : Command

    data class Seek(val positionMillis: Long, val requestId: Int) : Command

    data class Speed(val speed: Float) : Command

    data object Play : Command

    data object Pause : Command
  }
}
