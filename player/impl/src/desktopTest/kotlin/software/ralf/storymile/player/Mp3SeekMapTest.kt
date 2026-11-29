package software.ralf.storymile.player

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import kotlin.test.Test
import kotlinx.coroutines.test.runTest

class Mp3SeekMapTest {
  @Test
  fun `Info maps a constant bitrate after skipping a large ID3 tag`() = runTest {
    val tagSize = 1 shl 20
    val frameOffset = tagSize + 20L
    val header =
      byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 4, 0, 0x10, 0, 64, 0, 0)
    val frame = mp3Frame()
    frame.writeTag(offset = 13, tag = "Info")
    frame.writeNumber(offset = 17, value = 3, size = 4)
    frame.writeNumber(offset = 21, value = 20_000, size = 4)
    frame.writeNumber(offset = 25, value = 7_680_384, size = 4)
    val source =
      HeaderSource(
        frame = frame,
        length = frameOffset + 7_680_384,
        prefix = header,
        frameOffset = frameOffset,
      )

    val map = checkNotNull(Mp3SeekMap.read(source))

    assertThat(map.durationMillis).isEqualTo(480_000)
    assertThat(map.seekPoint(250)).isNull()
    assertThat(map.seekPoint(240_000))
      .isEqualTo(Mp3SeekPoint(byteOffset = frameOffset + 3_824_256, positionMillis = 238_992))
    assertThat(source.bytesRead).isEqualTo(header.size + frame.size)
  }

  @Test
  fun `Xing uses indexed byte offsets for variable bitrate`() = runTest {
    val frame = mp3Frame()
    frame.writeTag(offset = 13, tag = "Xing")
    frame.writeNumber(offset = 17, value = 7, size = 4)
    frame.writeNumber(offset = 21, value = 20_000, size = 4)
    frame.writeNumber(offset = 25, value = 7_680_384, size = 4)
    for (index in 0..99) {
      frame[29 + index] = (index * index * 256 / 10_000).toByte()
    }
    val source = HeaderSource(frame = frame, length = 7_680_384)

    val map = checkNotNull(Mp3SeekMap.read(source))

    assertThat(map.seekPoint(241_000))
      .isEqualTo(Mp3SeekPoint(byteOffset = 1_920_096, positionMillis = 240_000))

    frame[50] = 0
    assertThat(Mp3SeekMap.read(source)).isNull()
  }

  @Test
  fun `Info rejects a byte count that cannot match the declared frames`() = runTest {
    val frame = mp3Frame()
    frame.writeTag(offset = 13, tag = "Info")
    frame.writeNumber(offset = 17, value = 3, size = 4)
    frame.writeNumber(offset = 21, value = 20_000, size = 4)
    frame.writeNumber(offset = 25, value = 4_000_384, size = 4)

    assertThat(Mp3SeekMap.read(HeaderSource(frame = frame, length = 4_000_384))).isNull()
  }

  @Test
  fun `VBRI starts at the indexed frame group before the seek`() = runTest {
    val frame = mp3Frame()
    frame.writeTag(offset = 36, tag = "VBRI")
    frame.writeNumber(offset = 40, value = 1, size = 2)
    frame.writeNumber(offset = 46, value = 700_000, size = 4)
    frame.writeNumber(offset = 50, value = 2_000, size = 4)
    frame.writeNumber(offset = 54, value = 4, size = 2)
    frame.writeNumber(offset = 56, value = 1, size = 2)
    frame.writeNumber(offset = 58, value = 3, size = 2)
    frame.writeNumber(offset = 60, value = 500, size = 2)
    frame.writeNumber(offset = 62, value = 120_000, size = 3)
    frame.writeNumber(offset = 65, value = 160_000, size = 3)
    frame.writeNumber(offset = 68, value = 180_000, size = 3)
    frame.writeNumber(offset = 71, value = 240_000, size = 3)
    val source = HeaderSource(frame = frame, length = 700_384)

    val map = checkNotNull(Mp3SeekMap.read(source))

    assertThat(map.durationMillis).isEqualTo(48_000)
    assertThat(map.seekPoint(36_999))
      .isEqualTo(Mp3SeekPoint(byteOffset = 280_384, positionMillis = 24_000))
  }

  @Test
  fun `a frame header alone cannot prove a constant bitrate`() = runTest {
    val source = HeaderSource(frame = mp3Frame(), length = 100_000)

    assertThat(Mp3SeekMap.read(source)).isNull()
  }

  @Test
  fun `a non-range source skips the metadata read`() = runTest {
    val source = HeaderSource(frame = mp3Frame(), length = 100_000, supportsRanges = false)

    assertThat(Mp3SeekMap.read(source)).isNull()
    assertThat(source.bytesRead).isEqualTo(0)
  }

  @Test
  fun `scans cached variable-bitrate frames without seek metadata`() = runTest {
    val id3 = "ID3".encodeToByteArray().copyOf(10).apply { this[3] = 3 }
    val lowBitrate = mp3Frame()
    val highBitrate = lowBitrate.copyOf(480).apply { this[2] = 0xe4.toByte() }
    val pair = lowBitrate + highBitrate
    val audio = ByteArray(pair.size * 750)
    repeat(750) { index ->
      pair.copyInto(destination = audio, destinationOffset = index * pair.size)
    }
    val bytes = id3 + audio
    val chunkSize = id3.size + pair.size * 75 + 2
    val cachedBytes = bytes.size - 200
    val source = CachedSource(bytes = bytes, cachedBytes = cachedBytes, chunkSize = chunkSize)

    val map = checkNotNull(Mp3SeekMap.scan(episode = source, length = cachedBytes.toLong()))

    assertThat(map.durationMillis).isEqualTo(1_499 * 24L)
    assertThat(map.seekPoint(1_500)).isNull()
    assertThat(map.seekPoint(35_900))
      .isEqualTo(
        Mp3SeekPoint(
          byteOffset = id3.size + pair.size * 717L + lowBitrate.size,
          positionMillis = 1_435 * 24L,
        ),
      )
  }

  @Test
  fun `an isolated frame header cannot supply a cached seek point`() = runTest {
    val bytes = mp3Frame().copyOf(120_000)
    val source = CachedSource(bytes = bytes, cachedBytes = bytes.size, chunkSize = 64 * 1024)

    assertThat(Mp3SeekMap.scan(episode = source, length = bytes.size.toLong())).isNull()
  }

  private fun mp3Frame(): ByteArray =
    byteArrayOf(0xff.toByte(), 0xf3.toByte(), 0xc4.toByte(), 0xc4.toByte()).copyOf(384)

  private fun ByteArray.writeTag(offset: Int, tag: String) {
    tag.encodeToByteArray().copyInto(this, destinationOffset = offset)
  }

  private fun ByteArray.writeNumber(offset: Int, value: Int, size: Int) {
    for (index in 0 until size) {
      this[offset + size - 1 - index] = (value shr (index * 8)).toByte()
    }
  }

  private class CachedSource(
    private val bytes: ByteArray,
    private val cachedBytes: Int,
    private val chunkSize: Int,
  ) : EpisodeBytes {
    override suspend fun info() =
      EpisodeByteInfo(
        length = bytes.size.toLong(),
        contentType = "audio/mpeg",
        supportsRanges = false,
      )

    override suspend fun read(position: Long, maxBytes: Int): ByteArray {
      val start = position.toInt()
      check(start in 0 until cachedBytes && maxBytes <= cachedBytes - start)
      val chunkEnd = (start / chunkSize + 1) * chunkSize
      return bytes.copyOfRange(fromIndex = start, toIndex = minOf(start + maxBytes, chunkEnd))
    }

    override fun close() = Unit
  }

  private class HeaderSource(
    private val frame: ByteArray,
    private val length: Long,
    private val supportsRanges: Boolean = true,
    private val prefix: ByteArray = byteArrayOf(),
    private val frameOffset: Long = 0,
  ) : EpisodeBytes {
    var bytesRead = 0
      private set

    override suspend fun info(): EpisodeByteInfo {
      return EpisodeByteInfo(
        length = length,
        contentType = "audio/mpeg",
        supportsRanges = supportsRanges,
      )
    }

    override suspend fun read(position: Long, maxBytes: Int): ByteArray {
      val bytes = if (position < frameOffset) prefix else frame
      val offset = (if (position < frameOffset) position else position - frameOffset).toInt()
      if (offset !in bytes.indices) return byteArrayOf()
      val end = (offset + minOf(71, maxBytes)).coerceAtMost(bytes.size)
      bytesRead += end - offset
      return bytes.copyOfRange(offset, end)
    }

    override fun close() = Unit
  }
}
