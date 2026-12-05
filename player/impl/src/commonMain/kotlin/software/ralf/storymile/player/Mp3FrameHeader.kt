package software.ralf.storymile.player

/** Timing and byte boundaries for one MPEG Layer III frame. */
internal class Mp3FrameHeader
private constructor(
  val size: Int,
  val sampleRate: Int,
  val samplesPerFrame: Int,
  val bitrateKbps: Int,
  val xingOffset: Int,
  val hasCrc: Boolean,
) {
  fun matchesTiming(other: Mp3FrameHeader): Boolean =
    sampleRate == other.sampleRate && samplesPerFrame == other.samplesPerFrame

  /** The Info frame may use a different bitrate than the following CBR audio frames. */
  fun matchesAudioLength(bytes: Long, frames: Long): Boolean {
    val isMpeg1 = samplesPerFrame == 1_152
    val factor = if (isMpeg1) 144_000 else 72_000
    return bitrates(isMpeg1).any { kbps ->
      val frameSize = factor * kbps / sampleRate
      bytes in frameSize * frames..(frameSize + 1) * frames
    }
  }

  fun durationMillis(frames: Long): Long = frames * samplesPerFrame * 1_000 / sampleRate

  fun timelineDurationMillis(frames: Long): Long? {
    val samples = frames * samplesPerFrame
    return if (samples > 0 && samples <= Int.MAX_VALUE - samplesPerFrame) {
      durationMillis(frames)
    } else {
      null
    }
  }

  companion object {
    const val ID3_HEADER_LENGTH = 10
    const val HEADER_LENGTH = 4
    private val mpeg1Bitrates =
      intArrayOf(32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
    private val mpeg2Bitrates =
      intArrayOf(8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)
    private val mpeg1SampleRates = intArrayOf(44_100, 48_000, 32_000)

    private fun bitrates(isMpeg1: Boolean): IntArray = if (isMpeg1) mpeg1Bitrates else mpeg2Bitrates

    fun firstFrameOffset(prefix: ByteArray): Long? {
      if ("ID3".indices.any { prefix[it].toInt() != "ID3"[it].code }) {
        return 0
      }
      val version = prefix.unsignedByte(3)
      if (version !in 2..4) {
        return null
      }
      var size = 0L
      for (index in 6..9) {
        val byte = prefix.unsignedByte(index)
        if (byte > 127) {
          return null
        }
        size = (size shl 7) or byte.toLong()
      }
      val footerSize = if (version == 4 && prefix.unsignedByte(5) and 0x10 != 0) 10 else 0
      return ID3_HEADER_LENGTH + size + footerSize
    }

    fun read(bytes: ByteArray, offset: Int = 0): Mp3FrameHeader? {
      val first = bytes.unsignedByte(offset + 1)
      if (bytes.unsignedByte(offset) != 0xff || first and 0xe6 != 0xe2) {
        return null
      }

      val version = (first shr 3) and 3
      val second = bytes.unsignedByte(offset + 2)
      val bitrateIndex = (second shr 4) and 15
      val sampleRateIndex = (second shr 2) and 3
      if (version == 1 || bitrateIndex !in 1..14 || sampleRateIndex == 3) {
        return null
      }

      val isMpeg1 = version == 3
      val rateDivisor = if (isMpeg1) 1 else if (version == 2) 2 else 4
      val sampleRate = mpeg1SampleRates[sampleRateIndex] / rateDivisor
      val bitrate = bitrates(isMpeg1)[bitrateIndex - 1]
      val padding = (second shr 1) and 1
      val size = (if (isMpeg1) 144_000 else 72_000) * bitrate / sampleRate + padding
      return Mp3FrameHeader(
        size = size,
        bitrateKbps = bitrate,
        hasCrc = first and 1 == 0,
        sampleRate = sampleRate,
        samplesPerFrame = if (isMpeg1) 1152 else 576,
        xingOffset =
          xingOffset(isMpeg1 = isMpeg1, mono = bytes.unsignedByte(offset + 3) shr 6 == 3),
      )
    }

    private fun xingOffset(isMpeg1: Boolean, mono: Boolean): Int {
      val sideInfoSize =
        when {
          isMpeg1 && mono -> 17
          isMpeg1 -> 32
          mono -> 9
          else -> 17
        }
      return HEADER_LENGTH + sideInfoSize
    }

    private fun ByteArray.unsignedByte(offset: Int): Int = this[offset].toInt() and 0xff
  }
}
