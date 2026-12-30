package software.ralf.storymile.player

/**
 * Estimates one MP3's duration from its delivered byte length and consecutive Layer III frames.
 * Pass serialized reads from the same representation. Overlapping reads count each frame once.
 */
internal class Mp3DurationEstimator {
  private val tag = ByteArray(Mp3FrameHeader.ID3_HEADER_LENGTH)
  private var tagBytes = 0
  private var audioStart = 0L
  private var frameStart = 0L
  // The first frame may advertise variable bitrate in its side information.
  private val prefix = ByteArray(42)
  private var prefixSize = 0
  private var header: Mp3FrameHeader? = null
  private var firstHeader: Mp3FrameHeader? = null
  // Constant bitrate streams repeat the same header for thousands of consecutive frames.
  private var lastHeader: Mp3FrameHeader? = null
  private var lastBits = 0
  private var frames = 0
  private var rejected = false
  private var rangeProbe: RangeProbe? = null
  private var trailingTag: Long? = null

  var durationMillis: Long? = null
    private set

  fun observe(position: Long, bytes: ByteArray, length: Long?) {
    if (rejected || position < 0 || position > Long.MAX_VALUE - bytes.size) {
      return
    }
    if (tagBytes < tag.size) {
      tagBytes =
        copyPrefix(
          position = position,
          bytes = bytes,
          start = 0L,
          destination = tag,
          copied = tagBytes,
        )
      if (tagBytes < tag.size) {
        return
      }
      val offset = Mp3FrameHeader.firstFrameOffset(tag)
      if (offset == null) {
        reject()
        return
      }
      audioStart = offset
      frameStart = offset
      if (offset == 0L) {
        tag.copyInto(prefix)
        prefixSize = tag.size
      }
    }

    sample(position = position, bytes = bytes, length = length)
    durationMillis = estimate(length)
  }

  private fun estimate(length: Long?): Long? {
    if (rejected || frames < SAMPLE_FRAMES || length == null || length < frameStart) {
      return null
    }
    val audioBytes = (trailingTag?.takeIf { length - it == 128L } ?: length) - audioStart
    if (audioBytes > Long.MAX_VALUE / 8) {
      return null
    }
    // The player presents episode time in whole seconds.
    return (audioBytes * 8 / checkNotNull(firstHeader).bitrateKbps).takeIf {
      it in 1..Int.MAX_VALUE * 1_000L
    }
  }

  private fun sample(position: Long, bytes: ByteArray, length: Long?) {
    if (bytes.isEmpty()) {
      return
    }
    val end = position + bytes.size
    val withinFrame = position - frameStart <= (header?.size ?: prefixSize)
    if (end <= frameStart || !withinFrame) {
      if (!resumeAt(position = position, bytes = bytes, length = length)) {
        return
      }
    }
    rangeProbe?.reset()
    scanFrames(position = position, bytes = bytes, length = length)
  }

  private fun scanFrames(position: Long, bytes: ByteArray, length: Long?) {
    val end = position + bytes.size
    while (!rejected && frameStart < end) {
      val frame = nextHeader(position = position, bytes = bytes, length = length) ?: return
      if (end - frameStart < frame.size) {
        return
      }
      firstHeader = firstHeader ?: frame
      frames = minOf(frames + 1, SAMPLE_FRAMES)
      startFrame(frameStart + frame.size)
    }
  }

  /** A range seek can skip frame headers in either direction. Confirm sync at the new position. */
  private fun resumeAt(position: Long, bytes: ByteArray, length: Long?): Boolean {
    val first = firstHeader ?: return false
    if (position < audioStart) {
      return false
    }
    val probe = rangeProbe ?: RangeProbe().also { rangeProbe = it }
    val offset = probe.findSync(position = position, bytes = bytes, first = first) ?: return false
    val start = probe.start + offset
    if (frames < SAMPLE_FRAMES) {
      // A seek during startup must still provide eight consecutive frames.
      frames = 0
    }
    startFrame(start)
    scanFrames(position = start, bytes = probe.sample(offset), length = length)
    probe.reset()
    return true
  }

  private fun nextHeader(position: Long, bytes: ByteArray, length: Long?): Mp3FrameHeader? {
    val target = if (frameStart == audioStart) prefix.size else Mp3FrameHeader.HEADER_LENGTH
    prefixSize =
      copyPrefix(
        position = position,
        bytes = bytes,
        start = frameStart,
        destination = prefix,
        copied = prefixSize,
        target = target,
      )
    if (prefixSize < Mp3FrameHeader.HEADER_LENGTH) {
      return null
    }
    val frame = header ?: readHeader()
    if (frame == null && length != null && length - frameStart == 128L && hasMarker(0, "TAG")) {
      // The optional trailing ID3v1 tag contains no audio.
      trailingTag = frameStart
      return null
    }
    if (frame == null || !matches(frame)) {
      reject()
      return null
    }
    header = frame
    if (frameStart == audioStart) {
      if (prefixSize < minOf(frame.size, target)) {
        return null
      }
      if (hasIndex(frame)) {
        reject()
        return null
      }
    }
    return frame
  }

  /** Reuse a parsed frame only when all four bytes match, including padding and CRC flags. */
  private fun readHeader(): Mp3FrameHeader? {
    val bits =
      (prefix[0].toInt() shl 24) or
        ((prefix[1].toInt() and 0xff) shl 16) or
        ((prefix[2].toInt() and 0xff) shl 8) or
        (prefix[3].toInt() and 0xff)
    if (bits == lastBits) {
      return lastHeader
    }
    lastBits = bits
    lastHeader = Mp3FrameHeader.read(prefix)
    return lastHeader
  }

  private fun matches(frame: Mp3FrameHeader): Boolean =
    firstHeader?.let { it.matchesTiming(frame) && it.bitrateKbps == frame.bitrateKbps } ?: true

  private fun startFrame(position: Long) {
    frameStart = position
    prefixSize = 0
    header = null
  }

  private fun hasIndex(frame: Mp3FrameHeader): Boolean =
    hasMarker(frame.xingOffset, "Xing") ||
      hasMarker(frame.xingOffset, "Info") ||
      (frame.hasCrc &&
        (hasMarker(frame.xingOffset + 2, "Xing") || hasMarker(frame.xingOffset + 2, "Info"))) ||
      hasMarker(36, "VBRI")

  private fun hasMarker(offset: Int, marker: String): Boolean =
    offset + marker.length <= prefixSize &&
      marker.indices.all { prefix[offset + it].toInt() == marker[it].code }

  private fun reject() {
    rejected = true
    durationMillis = null
  }

  /** Extend a small header buffer only when this read covers the next missing byte. */
  private fun copyPrefix(
    position: Long,
    bytes: ByteArray,
    start: Long,
    destination: ByteArray,
    copied: Int,
    target: Int = destination.size,
  ): Int {
    val offset = start + copied - position
    if (copied >= target || offset !in 0 until bytes.size.toLong()) {
      return copied
    }
    val count = minOf(target - copied, bytes.size - offset.toInt())
    bytes.copyInto(
      destination = destination,
      destinationOffset = copied,
      startIndex = offset.toInt(),
      endIndex = offset.toInt() + count,
    )
    return copied + count
  }

  private companion object {
    const val SAMPLE_FRAMES = 8
  }

  /**
   * Search one bounded range for three adjacent Layer III headers, even across fragmented reads.
   */
  private class RangeProbe {
    // Any byte in Layer III audio is at most 1441 bytes from the next header.
    private val buffer = ByteArray(3 * 1441 + Mp3FrameHeader.HEADER_LENGTH)
    var start = -1L
      private set

    private var size = 0
    private var offset = 0

    fun findSync(position: Long, bytes: ByteArray, first: Mp3FrameHeader): Int? {
      if (start < 0 || position - start !in 0..size.toLong()) {
        reset()
        start = position
      }
      val sourceOffset = (size - (position - start)).toInt()
      val count = minOf(buffer.size - size, bytes.size - sourceOffset)
      if (count <= 0) {
        return null
      }
      bytes.copyInto(
        destination = buffer,
        destinationOffset = size,
        startIndex = sourceOffset,
        endIndex = sourceOffset + count,
      )
      size += count

      val lastHeader = size - Mp3FrameHeader.HEADER_LENGTH
      while (offset <= lastHeader && offset < 1441) {
        var next = offset
        var valid = 0
        while (valid < 3) {
          // Wait for the rest of this candidate.
          if (next > lastHeader) {
            return null
          }
          val candidate =
            Mp3FrameHeader.read(buffer, next)?.takeIf { first.matchesTiming(it) } ?: break
          next += candidate.size
          valid++
        }
        if (valid == 3) {
          return offset
        }
        offset++
      }
      return null
    }

    fun sample(offset: Int): ByteArray = buffer.copyOfRange(offset, size)

    fun reset() {
      start = -1
      size = 0
      offset = 0
    }
  }
}
