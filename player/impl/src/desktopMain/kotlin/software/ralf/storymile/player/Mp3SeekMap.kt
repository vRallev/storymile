package software.ralf.storymile.player

internal class Mp3SeekMap
private constructor(
  val durationMillis: Long,
  private val pointAt: (Long) -> Mp3SeekPoint?,
) {

  fun seekPoint(positionMillis: Long): Mp3SeekPoint? {
    val anchorMillis = positionMillis.coerceIn(0, durationMillis) - DECODER_PREROLL_MILLIS
    return if (anchorMillis > 0) pointAt(anchorMillis) else null
  }

  companion object {
    private const val ID3_HEADER_LENGTH = 10
    private const val MPEG_HEADER_LENGTH = 4
    private const val DECODER_PREROLL_MILLIS = 1_000
    private const val XING_TOC_ENTRIES = 100
    private const val VBRI_OFFSET = 36
    private val mpeg1Bitrates =
      intArrayOf(32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
    private val mpeg2Bitrates =
      intArrayOf(8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)
    private val mpeg1SampleRates = intArrayOf(44_100, 48_000, 32_000)

    suspend fun read(episode: EpisodeBytes): Mp3SeekMap? {
      val info = episode.info()
      val episodeLength = info.length ?: return null
      if (!info.supportsRanges || episodeLength < ID3_HEADER_LENGTH) return null

      val prefix = episode.readExact(position = 0, size = ID3_HEADER_LENGTH) ?: return null
      val frameOffset = firstFrameOffset(prefix) ?: return null
      val available = episodeLength - frameOffset
      if (available < MPEG_HEADER_LENGTH) return null

      val framePrefix =
        if (frameOffset == 0L) {
          prefix
        } else {
          episode.readExact(position = frameOffset, size = MPEG_HEADER_LENGTH) ?: return null
        }
      val header = readFrameHeader(framePrefix) ?: return null
      if (header.size > available || header.size < framePrefix.size) return null

      val frameRemainder =
        episode.readExact(
          position = frameOffset + framePrefix.size,
          size = header.size - framePrefix.size,
        ) ?: return null
      val frame = framePrefix + frameRemainder
      return readXing(frame, header, frameOffset, available)
        ?: readVbri(frame, header, frameOffset, available)
    }

    /** Maps complete MP3 frames within the cached prefix of [length] bytes. */
    suspend fun scan(episode: EpisodeBytes, length: Long): Mp3SeekMap? {
      if (length < ID3_HEADER_LENGTH) {
        return null
      }
      val prefix = episode.readExact(position = 0, size = ID3_HEADER_LENGTH) ?: return null
      var position = firstFrameOffset(prefix) ?: return null
      val input = ScanInput(episode = episode, length = length)
      val firstHeader = input.headerAt(position) ?: return null
      val framesPerPoint = firstHeader.sampleRate / firstHeader.samplesPerFrame
      val offsets = mutableListOf<Long>()
      var frames = 0L
      while (true) {
        val header = input.headerAt(position)?.takeIf { it.matchesTiming(firstHeader) } ?: break
        if (frames % framesPerPoint == 0L) {
          offsets += position
        }
        frames++
        position += header.size
      }
      val durationMillis = firstHeader.timelineDurationMillis(frames) ?: return null
      if (offsets.size < 2) {
        return null
      }
      return Mp3SeekMap(durationMillis) { positionMillis ->
        val frame = positionMillis * firstHeader.sampleRate / (firstHeader.samplesPerFrame * 1_000L)
        val pointIndex = (frame / framesPerPoint).toInt()
        if (pointIndex == 0) {
          null
        } else {
          Mp3SeekPoint(
            byteOffset = offsets[pointIndex],
            positionMillis = firstHeader.durationMillis(pointIndex.toLong() * framesPerPoint),
          )
        }
      }
    }

    private suspend fun EpisodeBytes.readExact(position: Long, size: Int): ByteArray? {
      val bytes = ByteArray(size)
      var copied = 0
      while (copied < size) {
        val part = read(position = position + copied, maxBytes = size - copied)
        if (part.isEmpty() || part.size > size - copied) return null
        part.copyInto(bytes, destinationOffset = copied)
        copied += part.size
      }
      return bytes
    }

    private fun firstFrameOffset(prefix: ByteArray): Long? {
      if (!prefix.hasTagAt(offset = 0, tag = "ID3")) return 0
      val version = prefix.unsignedByte(3)
      if (version !in 2..4) return null
      var size = 0L
      for (index in 6..9) {
        val byte = prefix.unsignedByte(index)
        if (byte > 127) return null
        size = (size shl 7) or byte.toLong()
      }
      val footerSize = if (version == 4 && prefix.unsignedByte(5) and 0x10 != 0) 10 else 0
      return ID3_HEADER_LENGTH + size + footerSize
    }

    private fun readFrameHeader(bytes: ByteArray, offset: Int = 0): FrameHeader? {
      val first = bytes.unsignedByte(offset + 1)
      if (bytes.unsignedByte(offset) != 0xff || first and 0xe6 != 0xe2) return null

      val version = (first shr 3) and 3
      val second = bytes.unsignedByte(offset + 2)
      val bitrateIndex = (second shr 4) and 15
      val sampleRateIndex = (second shr 2) and 3
      if (version == 1 || bitrateIndex !in 1..14 || sampleRateIndex == 3) return null

      val isMpeg1 = version == 3
      val rateDivisor = if (isMpeg1) 1 else if (version == 2) 2 else 4
      val sampleRate = mpeg1SampleRates[sampleRateIndex] / rateDivisor
      val bitrate = (if (isMpeg1) mpeg1Bitrates else mpeg2Bitrates)[bitrateIndex - 1]
      val padding = (second shr 1) and 1
      val size = (if (isMpeg1) 144_000 else 72_000) * bitrate / sampleRate + padding
      return FrameHeader(
        size = size,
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
      return MPEG_HEADER_LENGTH + sideInfoSize
    }

    private fun readXing(
      frame: ByteArray,
      header: FrameHeader,
      frameOffset: Long,
      available: Long,
    ): Mp3SeekMap? {
      val offset = header.xingOffset
      val cbr = frame.hasTagAt(offset, "Info")
      if (!cbr && !frame.hasTagAt(offset, "Xing")) return null
      if (offset + 12 > frame.size) return null

      val flags = frame.unsignedNumber(offset = offset + 4, size = 4)
      if (flags and 1 == 0L) return null
      val frames = frame.unsignedNumber(offset = offset + 8, size = 4)
      val durationMillis = header.timelineDurationMillis(frames) ?: return null

      val hasByteCount = flags and 2 != 0L
      val dataBytes =
        if (hasByteCount) {
          if (offset + 16 > frame.size) return null
          frame.unsignedNumber(offset = offset + 12, size = 4)
        } else {
          available
        }
      if (dataBytes <= header.size || dataBytes > available) return null
      if (cbr) {
        return readInfo(header, frameOffset, dataBytes - header.size, frames, durationMillis)
      }
      if (!hasByteCount || flags and 4 == 0L) return null
      return readXingTable(frame, offset + 16, frameOffset, dataBytes, header, durationMillis)
    }

    private fun readInfo(
      header: FrameHeader,
      frameOffset: Long,
      audioBytes: Long,
      frames: Long,
      durationMillis: Long,
    ): Mp3SeekMap? {
      val isMpeg1 = header.samplesPerFrame == 1_152
      val bitrates = if (isMpeg1) mpeg1Bitrates else mpeg2Bitrates
      val bitrateFactor = if (isMpeg1) 144_000 else 72_000
      // The metadata frame may use a different bitrate. Check all legal CBR frame sizes.
      val consistent = bitrates.any { kbps ->
        val frameSize = bitrateFactor * kbps / header.sampleRate
        audioBytes in frameSize * frames..(frameSize + 1) * frames
      }
      if (!consistent) return null
      return Mp3SeekMap(durationMillis) { positionMillis ->
        val anchorFrame = positionMillis * header.sampleRate / (header.samplesPerFrame * 1_000)
        Mp3SeekPoint(
          byteOffset = frameOffset + header.size + anchorFrame * audioBytes / frames,
          positionMillis = header.durationMillis(anchorFrame),
        )
      }
    }

    private fun readXingTable(
      frame: ByteArray,
      start: Int,
      frameOffset: Long,
      dataBytes: Long,
      header: FrameHeader,
      durationMillis: Long,
    ): Mp3SeekMap? {
      if (start + XING_TOC_ENTRIES > frame.size) return null
      val table =
        IntArray(XING_TOC_ENTRIES + 1) { index ->
          if (index == XING_TOC_ENTRIES) 256 else frame.unsignedByte(start + index)
        }
      if (table[0] != 0 || table[99] == 0) return null
      for (index in 1 until XING_TOC_ENTRIES) {
        if (table[index] < table[index - 1]) return null
      }
      return Mp3SeekMap(durationMillis) { positionMillis ->
        val percent = positionMillis.toDouble() * XING_TOC_ENTRIES / durationMillis
        val index = percent.toInt()
        val scaled = table[index] + (table[index + 1] - table[index]) * (percent - index)
        val relativeOffset = (scaled * dataBytes / 256).toLong()
        if (relativeOffset < header.size) {
          Mp3SeekPoint(byteOffset = 0, positionMillis = 0)
        } else {
          Mp3SeekPoint(byteOffset = frameOffset + relativeOffset, positionMillis = positionMillis)
        }
      }
    }

    private fun readVbri(
      frame: ByteArray,
      header: FrameHeader,
      frameOffset: Long,
      available: Long,
    ): Mp3SeekMap? {
      if (!frame.hasTagAt(VBRI_OFFSET, "VBRI") || VBRI_OFFSET + 26 > frame.size) return null
      val version = frame.unsignedNumber(offset = VBRI_OFFSET + 4, size = 2)
      val dataBytes = frame.unsignedNumber(offset = VBRI_OFFSET + 10, size = 4)
      val frames = frame.unsignedNumber(offset = VBRI_OFFSET + 14, size = 4)
      val entries = frame.unsignedNumber(offset = VBRI_OFFSET + 18, size = 2).toInt()
      val scale = frame.unsignedNumber(offset = VBRI_OFFSET + 20, size = 2)
      val entrySize = frame.unsignedNumber(offset = VBRI_OFFSET + 22, size = 2).toInt()
      val framesPerEntry = frame.unsignedNumber(offset = VBRI_OFFSET + 24, size = 2)
      if (version != 1L || dataBytes <= header.size || dataBytes > available) return null
      if (entries == 0 || scale == 0L || entrySize !in 1..4 || framesPerEntry == 0L) return null
      if (frames !in ((entries - 1) * framesPerEntry + 1)..(entries * framesPerEntry)) return null
      val durationMillis = header.timelineDurationMillis(frames) ?: return null
      val offsets =
        readVbriOffsets(frame, header, frameOffset, available, dataBytes, entries, scale, entrySize)
          ?: return null

      val groupSamples = framesPerEntry * header.samplesPerFrame
      return Mp3SeekMap(durationMillis) { positionMillis ->
        val group = (positionMillis * header.sampleRate / (groupSamples * 1_000)).toInt()
        Mp3SeekPoint(
          byteOffset = offsets[group],
          positionMillis = header.durationMillis(group * framesPerEntry),
        )
      }
    }

    private fun readVbriOffsets(
      frame: ByteArray,
      header: FrameHeader,
      frameOffset: Long,
      available: Long,
      dataBytes: Long,
      entries: Int,
      scale: Long,
      entrySize: Int,
    ): LongArray? {
      val tableStart = VBRI_OFFSET + 26
      if (tableStart + entries * entrySize > frame.size) return null
      val offsets = LongArray(entries)
      var relativeOffset = header.size.toLong()
      for (index in offsets.indices) {
        if (relativeOffset >= available) return null
        offsets[index] = frameOffset + relativeOffset
        val groupSize =
          frame.unsignedNumber(offset = tableStart + index * entrySize, size = entrySize)
        if (groupSize == 0L) return null
        relativeOffset += groupSize * scale
      }
      val roundingBytes = entries * (scale - 1)
      if (relativeOffset - roundingBytes > available) return null
      if (relativeOffset !in (dataBytes - roundingBytes)..(dataBytes + header.size + roundingBytes))
        return null
      // Let the regular decoder handle the first group, including any leading metadata.
      offsets[0] = 0
      return offsets
    }

    private fun ByteArray.hasTagAt(offset: Int, tag: String): Boolean {
      return offset + tag.length <= size &&
        tag.indices.all { index ->
          unsignedByte(offset + index) == tag[index].code
        }
    }

    private fun ByteArray.unsignedByte(offset: Int): Int = this[offset].toInt() and 0xff

    private fun ByteArray.unsignedNumber(offset: Int, size: Int): Long {
      var value = 0L
      for (index in offset until offset + size) {
        value = (value shl 8) or unsignedByte(index).toLong()
      }
      return value
    }
  }

  private class ScanInput(private val episode: EpisodeBytes, private val length: Long) {
    private var buffer = ByteArray(0)
    private var start = 0L

    suspend fun headerAt(position: Long): FrameHeader? {
      if (position > length - MPEG_HEADER_LENGTH) {
        return null
      }
      val offset = position - start
      if (offset in 0..(buffer.size - MPEG_HEADER_LENGTH).toLong()) {
        return completeHeader(position = position, offset = offset.toInt())
      }
      start = position
      buffer =
        episode.read(
          position = position,
          maxBytes = minOf(length - position, EpisodeChunkCache.CHUNK_SIZE).toInt(),
        )
      if (buffer.size < MPEG_HEADER_LENGTH) {
        // A header can span two cached chunks.
        buffer = episode.readExact(position = position, size = MPEG_HEADER_LENGTH) ?: return null
      }
      return completeHeader(position = position, offset = 0)
    }

    private fun completeHeader(position: Long, offset: Int): FrameHeader? =
      readFrameHeader(bytes = buffer, offset = offset)?.takeIf { it.size <= length - position }
  }

  private data class FrameHeader(
    val size: Int,
    val sampleRate: Int,
    val samplesPerFrame: Int,
    val xingOffset: Int,
  ) {
    fun matchesTiming(other: FrameHeader): Boolean =
      sampleRate == other.sampleRate && samplesPerFrame == other.samplesPerFrame

    fun durationMillis(frames: Long): Long = frames * samplesPerFrame * 1_000 / sampleRate

    fun timelineDurationMillis(frames: Long): Long? {
      val samples = frames * samplesPerFrame
      return if (samples > 0 && samples <= Int.MAX_VALUE - samplesPerFrame) {
        durationMillis(frames)
      } else {
        null
      }
    }
  }
}
