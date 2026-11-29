package software.ralf.storymile.player

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.nio.ByteBuffer
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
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
  private val lock = Any()
  private var closed = false
  private var generation = 0L
  private var preparation: Job? = null
  private var session: Session? = null
  private var playRequested = false
  private var speed = 1f
  private val job = coroutineScope.launch {
    try {
      while (true) {
        val command =
          if (synchronized(lock) { playRequested && session != null }) {
            withTimeoutOrNull(10) { commands.receive() }
          } else {
            commands.receive()
          }
        synchronized(lock) {
          if (!closed) {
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
          } else {
            command?.release()
          }
        }
      }
    } finally {
      try {
        synchronized(lock) {
          closed = true
          releaseSource()
          state.update { it.copy(isPlaying = false, playWhenReady = false) }
        }
      } finally {
        commands.cancel()
      }
    }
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

  override fun seekTo(positionMillis: Long) {
    send { Command.Seek(positionMillis.coerceAtLeast(0)) }
  }

  override fun setSpeed(speed: Float) {
    require(speed.isFinite() && speed > 0) { "Playback speed must be positive." }
    send { Command.Speed(speed) }
  }

  override fun close() {
    try {
      synchronized(lock) {
        closed = true
        releaseSource()
        state.update { it.copy(isPlaying = false, playWhenReady = false) }
      }
    } finally {
      job.cancel()
    }
  }

  private inline fun send(createCommand: () -> Command) {
    synchronized(lock) {
      if (closed) {
        return
      }
      val command = createCommand()
      if (commands.trySend(command).isFailure) {
        command.release()
      }
    }
  }

  private fun handle(command: Command, coroutineScope: CoroutineScope) {
    when (command) {
      is Command.SetSource -> prepare(command, coroutineScope)
      is Command.Prepared -> prepared(command)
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
      is Command.Seek -> seek(command.positionMillis)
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
      state.value = State(source = source)
    } catch (failure: Throwable) {
      command.release()
      throw failure
    }
    if (source == null) {
      return
    }
    val requestedGeneration = generation
    val job = coroutineScope.launch {
      try {
        val episode = command.episode
        if (episode == null) {
          val audio = decode(source)
          if (
            !isActive || commands.trySend(Command.Prepared(requestedGeneration, audio)).isFailure
          ) {
            audio.close()
          }
        } else {
          decodeEpisode(episode = episode, requestedGeneration = requestedGeneration)
        }
      } catch (exception: Throwable) {
        if (exception is CancellationException) {
          throw exception
        }
        commands.send(Command.Failed(requestedGeneration, exception))
      }
    }
    job.invokeOnCompletion { command.release() }
    preparation = job
  }

  private suspend fun decodeEpisode(episode: EpisodeBytes, requestedGeneration: Long) {
    val coroutineContext = currentCoroutineContext()
    Mp3Decoder.decode(episode) { audio ->
      coroutineContext.ensureActive()
      if (commands.trySend(Command.Prepared(requestedGeneration, audio)).isFailure) {
        throw CancellationException("Audio player is closed.")
      }
    }
    commands.trySend(Command.Completed(requestedGeneration))
  }

  private fun releaseSource() {
    generation++
    preparation?.cancel()
    preparation = null
    playRequested = false
    val previous = session
    session = null
    previous?.close()
  }

  private fun prepared(command: Command.Prepared) {
    if (command.generation == generation) {
      val prepared = Session(command.audio)
      session = prepared
      prepared.reset(state.value.positionMillis)
      state.update {
        it.copy(
          durationMillis = command.audio.durationMillis,
          isReady = true,
        )
      }
    } else {
      command.release()
    }
  }

  private fun completed(command: Command.Completed) {
    if (command.generation != generation) {
      return
    }
    val current = session ?: return
    val duration = current.audio.durationMillis
    state.update { it.copy(durationMillis = duration) }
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

  private fun seek(positionMillis: Long) {
    val current = session
    if (current == null) {
      state.update { it.copy(positionMillis = positionMillis, hasEnded = false) }
    } else {
      current.reset(positionMillis)
      state.update { it.copy(hasEnded = false) }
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
      )
    }
  }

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

    fun reset(positionMillis: Long) {
      output?.stop()
      output?.flush()
      segmentPositionMillis = clampPosition(positionMillis)
      segmentOutputFrame = output?.playedFrames ?: 0
      val maximumPosition = Int.MAX_VALUE * 1_000L / audio.sampleRate
      inputFrame =
        (segmentPositionMillis.coerceAtMost(maximumPosition) * audio.sampleRate / 1_000).toInt()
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

  private sealed interface Command {
    fun release() {
      when (this) {
        is SetSource -> episode?.close()
        is Prepared -> audio.close()
        else -> Unit
      }
    }

    data class SetSource(val source: String?, val episode: EpisodeBytes? = null) : Command

    data class Prepared(val generation: Long, val audio: PcmAudio) : Command

    data class Completed(val generation: Long) : Command

    data class Failed(val generation: Long, val exception: Throwable) : Command

    data class Seek(val positionMillis: Long) : Command

    data class Speed(val speed: Float) : Command

    data object Play : Command

    data object Pause : Command
  }
}
