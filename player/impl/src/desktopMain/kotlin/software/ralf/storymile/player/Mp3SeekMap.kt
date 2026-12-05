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

    private const val DECODER_PREROLL_MILLIS = 1_000
    private const val XING_TOC_ENTRIES = 100
    private const val VBRI_OFFSET = 36

    suspend fun read(episode: EpisodeBytes): Mp3SeekMap? {
      val info = episode.info()
      val episodeLength = info.length ?: return null
      if (!info.supportsRanges || episodeLength < Mp3FrameHeader.ID3_HEADER_LENGTH) return null

      val prefix =
        episode.readExact(position = 0, size = Mp3FrameHeader.ID3_HEADER_LENGTH) ?: return null
      val frameOffset = Mp3FrameHeader.firstFrameOffset(prefix) ?: return null
      val available = episodeLength - frameOffset
      if (available < Mp3FrameHeader.HEADER_LENGTH) return null

      val framePrefix =
        if (frameOffset == 0L) {
          prefix
        } else {
          episode.readExact(position = frameOffset, size = Mp3FrameHeader.HEADER_LENGTH)
            ?: return null
        }
      val header = Mp3FrameHeader.read(framePrefix) ?: return null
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
      if (length < Mp3FrameHeader.ID3_HEADER_LENGTH) {
        return null
      }
      val prefix =
        episode.readExact(position = 0, size = Mp3FrameHeader.ID3_HEADER_LENGTH) ?: return null
      var position = Mp3FrameHeader.firstFrameOffset(prefix) ?: return null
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

    private fun readXing(
      frame: ByteArray,
      header: Mp3FrameHeader,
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
      header: Mp3FrameHeader,
      frameOffset: Long,
      audioBytes: Long,
      frames: Long,
      durationMillis: Long,
    ): Mp3SeekMap? {
      if (!header.matchesAudioLength(bytes = audioBytes, frames = frames)) {
        return null
      }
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
      header: Mp3FrameHeader,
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
      header: Mp3FrameHeader,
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
      header: Mp3FrameHeader,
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

    suspend fun headerAt(position: Long): Mp3FrameHeader? {
      if (position > length - Mp3FrameHeader.HEADER_LENGTH) {
        return null
      }
      val offset = position - start
      if (offset in 0..(buffer.size - Mp3FrameHeader.HEADER_LENGTH).toLong()) {
        return completeHeader(position = position, offset = offset.toInt())
      }
      start = position
      buffer =
        episode.read(
          position = position,
          maxBytes = minOf(length - position, EpisodeChunkCache.CHUNK_SIZE).toInt(),
        )
      if (buffer.size < Mp3FrameHeader.HEADER_LENGTH) {
        // A header can span two cached chunks.
        buffer =
          episode.readExact(position = position, size = Mp3FrameHeader.HEADER_LENGTH) ?: return null
      }
      return completeHeader(position = position, offset = 0)
    }

    private fun completeHeader(position: Long, offset: Int): Mp3FrameHeader? =
      Mp3FrameHeader.read(bytes = buffer, offset = offset)?.takeIf { it.size <= length - position }
  }
}
