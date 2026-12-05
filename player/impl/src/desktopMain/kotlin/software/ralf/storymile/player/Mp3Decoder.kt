package software.ralf.storymile.player

import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardOpenOption.DELETE_ON_CLOSE
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.WRITE
import javazoom.jl.decoder.Bitstream
import javazoom.jl.decoder.Decoder
import javazoom.jl.decoder.Header
import javazoom.jl.decoder.SampleBuffer
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

internal object Mp3Decoder {
  suspend fun decode(source: String): PcmAudio {
    val connection = URI(source).toURL().openConnection()
    connection.connectTimeout = 10_000
    connection.readTimeout = 10_000
    return connection.getInputStream().buffered().use { decode(it, onPrepared = null) }
  }

  suspend fun decode(
    episode: EstimatingEpisodeBytes,
    seekMap: Mp3SeekMap? = null,
    seekPoint: Mp3SeekPoint? = null,
    onPrepared: (PcmAudio) -> Unit,
  ) {
    val map = seekMap ?: detectSeekMap(episode)
    val input =
      EpisodeInputStream(
        episode = episode,
        position = seekPoint?.byteOffset ?: 0L,
        job = currentCoroutineContext()[Job],
      )
    input.buffered().use {
      decode(
        input = it,
        onPrepared = onPrepared,
        seekMap = map,
        seekPoint = seekPoint,
        durationEstimate = episode.estimatedDurationMillis.takeIf { map == null },
      )
    }
  }

  private suspend fun detectSeekMap(episode: EpisodeBytes): Mp3SeekMap? =
    try {
      Mp3SeekMap.read(episode)
    } catch (_: IOException) {
      currentCoroutineContext().ensureActive()
      null
    }

  private suspend fun decode(
    input: InputStream,
    onPrepared: ((PcmAudio) -> Unit)?,
    seekMap: Mp3SeekMap? = null,
    seekPoint: Mp3SeekPoint? = null,
    durationEstimate: StateFlow<Long?>? = null,
  ): PcmAudio {
    val writer =
      PcmWriter(
        onPrepared = onPrepared,
        seekMap = seekMap,
        seekPoint = seekPoint,
        durationEstimate = durationEstimate,
      )
    try {
      val coroutineContext = currentCoroutineContext()
      val stream = Bitstream(input)
      try {
        val decoder = Decoder()
        while (true) {
          coroutineContext.ensureActive()
          writer.awaitDemand()
          val header = stream.readFrame() ?: break
          writer.writeFrame(
            header = header,
            decoded = decoder.decodeFrame(header, stream) as SampleBuffer,
          )
          stream.closeFrame()
        }
        return writer.finish()
      } finally {
        stream.close()
      }
    } catch (failure: Throwable) {
      writer.discardUnpublished()
      throw failure
    }
  }

  private fun openPcmFile(): FileChannel {
    val path = Files.createTempFile("storymile-audio", ".pcm")
    try {
      return FileChannel.open(path, READ, WRITE, DELETE_ON_CLOSE)
    } catch (exception: Exception) {
      Files.deleteIfExists(path)
      throw exception
    }
  }

  private class PcmWriter(
    private val onPrepared: ((PcmAudio) -> Unit)?,
    private val seekMap: Mp3SeekMap?,
    private val seekPoint: Mp3SeekPoint?,
    private val durationEstimate: StateFlow<Long?>?,
  ) {
    private val bytes = ByteBuffer.allocateDirect(64 * 1024).order(ByteOrder.LITTLE_ENDIAN)
    private val samples = bytes.asShortBuffer()
    private val file = openPcmFile()
    private var audio: FilePcmAudio? = null
    private var published = false
    private var skippedPcmFrames = 0

    suspend fun awaitDemand() {
      if (published) {
        audio?.awaitDemand()
      }
    }

    fun writeFrame(header: Header, decoded: SampleBuffer) {
      if (decoded.bufferLength == 0) {
        if (seekPoint != null && audio == null) {
          // Layer III may produce no output until it has rebuilt its bit reservoir after a seek.
          skippedPcmFrames += if (header.version() == Header.MPEG1) 1_152 else 576
        }
        return
      }
      val pcm =
        audio
          ?: FilePcmAudio(
              sampleRate = decoded.sampleFrequency,
              channels = decoded.channelCount,
              startFrame = startFrame(decoded.sampleFrequency),
              seekMap = seekMap,
              durationEstimate = durationEstimate,
              file = file,
            )
            .also { audio = it }
      check(pcm.sampleRate == decoded.sampleFrequency && pcm.channels == decoded.channelCount) {
        "The audio format changed within the episode."
      }
      if (samples.remaining() < decoded.bufferLength) {
        writeSamples(pcm)
      }
      samples.put(decoded.buffer, 0, decoded.bufferLength)
      if (
        !published && onPrepared != null && samples.position() >= pcm.sampleRate * pcm.channels / 2
      ) {
        writeSamples(pcm)
      }
    }

    fun finish(): FilePcmAudio {
      val pcm = checkNotNull(audio) { "The episode contains no MP3 audio." }
      writeSamples(pcm)
      check(pcm.frameCount > pcm.startFrame) { "The episode contains no MP3 audio." }
      pcm.finish()
      return pcm
    }

    fun discardUnpublished() {
      if (!published) {
        file.close()
      }
    }

    private fun startFrame(sampleRate: Int): Int {
      val anchorMillis = seekPoint?.positionMillis ?: 0L
      return Math.toIntExact(anchorMillis * sampleRate / 1_000 + skippedPcmFrames)
    }

    private fun writeSamples(pcm: FilePcmAudio) {
      bytes.limit(samples.position() * Short.SIZE_BYTES)
      while (bytes.hasRemaining()) {
        file.write(bytes)
      }
      pcm.updateFrameCount(file.position())
      if (!published && onPrepared != null) {
        onPrepared(pcm)
        published = true
      }
      bytes.clear()
      samples.clear()
    }
  }

  private class FilePcmAudio(
    sampleRate: Int,
    channels: Int,
    override val startFrame: Int,
    override val seekMap: Mp3SeekMap?,
    private val durationEstimate: StateFlow<Long?>?,
    private val file: FileChannel,
  ) : PcmAudio(sampleRate = sampleRate, channels = channels, frameCount = startFrame) {
    @Volatile
    override var frameCount: Int = startFrame
      private set

    @Volatile
    override var isComplete = false
      private set

    override val estimatedDurationMillis: Long?
      get() =
        if (isComplete) {
          null
        } else {
          // Java Sound uses signed Int sample-frame indices.
          durationEstimate?.value?.takeIf { it <= Int.MAX_VALUE * 1_000L / sampleRate }
        }

    private val readAheadFrames = sampleRate * 3
    private val requestedThrough = MutableStateFlow(readAheadLimit(startFrame))

    override fun requestFrames(frame: Int) {
      requestedThrough.value = readAheadLimit(frame)
    }

    private fun readAheadLimit(frame: Int): Int =
      (frame.toLong() + readAheadFrames).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    fun updateFrameCount(bytesWritten: Long) {
      frameCount = Math.toIntExact(startFrame + bytesWritten / Short.SIZE_BYTES / channels)
    }

    suspend fun awaitDemand() {
      if (requestedThrough.value <= frameCount) {
        requestedThrough.first { it > frameCount }
      }
    }

    fun finish() {
      isComplete = true
    }

    override fun readFrames(startFrame: Int, destination: ByteBuffer) {
      var offset = (startFrame.toLong() - this.startFrame) * channels * Short.SIZE_BYTES
      while (destination.hasRemaining()) {
        val count = file.read(destination, offset)
        check(count > 0) { "Could not read the decoded audio." }
        offset += count
      }
    }

    override fun close() {
      file.close()
    }
  }

  private class EpisodeInputStream(
    private val episode: EpisodeBytes,
    private var position: Long,
    private val job: Job?,
  ) : InputStream() {
    private val singleByte = ByteArray(1)

    override fun read(): Int =
      if (read(b = singleByte, off = 0, len = 1) == -1) -1 else singleByte[0].toInt() and 0xff

    override fun read(b: ByteArray, off: Int, len: Int): Int {
      if (len == 0) {
        return 0
      }
      val bytes =
        runBlocking(job ?: EmptyCoroutineContext) {
            // Keep transport failures available to the decoder's parent so it can report them.
            try {
              Result.success(episode.read(position = position, maxBytes = len))
            } catch (failure: Exception) {
              Result.failure(failure)
            }
          }
          .getOrThrow()
      if (bytes.isEmpty()) {
        return -1
      }
      bytes.copyInto(b, destinationOffset = off)
      position += bytes.size
      return bytes.size
    }
  }
}
