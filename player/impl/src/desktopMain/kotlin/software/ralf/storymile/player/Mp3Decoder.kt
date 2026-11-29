package software.ralf.storymile.player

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
import javazoom.jl.decoder.SampleBuffer
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

internal object Mp3Decoder {
  suspend fun decode(source: String): PcmAudio {
    val connection = URI(source).toURL().openConnection()
    connection.connectTimeout = 10_000
    connection.readTimeout = 10_000
    return connection.getInputStream().buffered().use { decode(it, onPrepared = null) }
  }

  suspend fun decode(episode: EpisodeBytes, onPrepared: (PcmAudio) -> Unit) {
    try {
      val input = EpisodeInputStream(episode = episode, job = currentCoroutineContext()[Job])
      input.buffered().use { decode(it, onPrepared) }
    } finally {
      episode.close()
    }
  }

  private suspend fun decode(input: InputStream, onPrepared: ((PcmAudio) -> Unit)?): PcmAudio {
    val writer = PcmWriter(onPrepared)
    try {
      val coroutineContext = currentCoroutineContext()
      val stream = Bitstream(input)
      try {
        val decoder = Decoder()
        while (true) {
          coroutineContext.ensureActive()
          writer.awaitDemand()
          val header = stream.readFrame() ?: break
          writer.writeFrame(decoder.decodeFrame(header, stream) as SampleBuffer)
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

  private class PcmWriter(private val onPrepared: ((PcmAudio) -> Unit)?) {
    private val bytes = ByteBuffer.allocateDirect(64 * 1024).order(ByteOrder.LITTLE_ENDIAN)
    private val samples = bytes.asShortBuffer()
    private val file = openPcmFile()
    private var audio: FilePcmAudio? = null
    private var published = false

    suspend fun awaitDemand() {
      if (published) {
        audio?.awaitDemand()
      }
    }

    fun writeFrame(decoded: SampleBuffer) {
      val pcm =
        audio
          ?: FilePcmAudio(
              sampleRate = decoded.sampleFrequency,
              channels = decoded.channelCount,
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
      check(pcm.frameCount > 0) { "The episode contains no MP3 audio." }
      pcm.finish()
      return pcm
    }

    fun discardUnpublished() {
      if (!published) {
        file.close()
      }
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
    private val file: FileChannel,
  ) : PcmAudio(sampleRate = sampleRate, channels = channels, frameCount = 0) {
    @Volatile
    override var frameCount: Int = 0
      private set

    @Volatile
    override var isComplete = false
      private set

    private val readAheadFrames = sampleRate * 3
    private val requestedThrough = MutableStateFlow(readAheadFrames)

    override fun requestFrames(frame: Int) {
      requestedThrough.value =
        (frame.toLong() + readAheadFrames).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    fun updateFrameCount(bytesWritten: Long) {
      frameCount = Math.toIntExact(bytesWritten / Short.SIZE_BYTES / channels)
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
      var offset = startFrame.toLong() * channels * Short.SIZE_BYTES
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

  private class EpisodeInputStream(private val episode: EpisodeBytes, private val job: Job?) :
    InputStream() {
    private var position = 0L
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
