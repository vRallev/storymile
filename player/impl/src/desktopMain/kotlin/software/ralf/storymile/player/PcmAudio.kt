package software.ralf.storymile.player

import java.nio.ByteBuffer

internal abstract class PcmAudio(
  val sampleRate: Int,
  val channels: Int,
  /** Exclusive end of the decoded portion, on the episode timeline. */
  open val frameCount: Int,
) : AutoCloseable {
  open val isComplete: Boolean
    get() = true

  /** First decoded frame on the episode timeline. */
  open val startFrame: Int
    get() = 0

  open val seekMap: Mp3SeekMap?
    get() = null

  /** Provisional total for display while the episode duration is unknown. */
  open val estimatedDurationMillis: Long?
    get() = null

  /** Exclusive end of decoded audio on the episode timeline, including after a range seek. */
  val decodedThroughMillis: Long
    get() = frameCount * 1_000L / sampleRate

  val durationMillis: Long
    get() =
      if (isComplete && (startFrame == 0 || seekMap == null)) {
        decodedThroughMillis
      } else {
        seekMap?.durationMillis ?: 0
      }

  /** Requests decoded samples around [frame] without blocking playback. */
  open fun requestFrames(frame: Int) = Unit

  /** Fills [destination] with interleaved 16-bit little-endian PCM from [startFrame]. */
  abstract fun readFrames(startFrame: Int, destination: ByteBuffer)
}
