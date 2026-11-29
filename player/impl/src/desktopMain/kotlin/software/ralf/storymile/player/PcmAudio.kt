package software.ralf.storymile.player

import java.nio.ByteBuffer

internal abstract class PcmAudio(
  val sampleRate: Int,
  val channels: Int,
  open val frameCount: Int,
) : AutoCloseable {
  open val isComplete: Boolean
    get() = true

  val durationMillis: Long
    get() = if (isComplete) frameCount * 1_000L / sampleRate else 0

  /** Requests decoded samples around [frame] without blocking playback. */
  open fun requestFrames(frame: Int) = Unit

  /** Fills [destination] with interleaved 16-bit little-endian PCM from [startFrame]. */
  abstract fun readFrames(startFrame: Int, destination: ByteBuffer)
}
