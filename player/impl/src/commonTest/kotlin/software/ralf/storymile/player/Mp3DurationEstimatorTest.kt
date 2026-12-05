package software.ralf.storymile.player

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import kotlin.test.Test

class Mp3DurationEstimatorTest {
  @Test
  fun `eight distinct frames give an estimate that excludes the ID3 tag and footer`() {
    val estimator = Mp3DurationEstimator()
    val id3 = byteArrayOf(0x49, 0x44, 0x33, 4, 0, 0x10, 0, 0, 0x40, 0)
    val start = 10L + 8192 + 10
    val length = start + 16_000_000
    // A native player can reread the prefix and jump straight over a large cover image.
    estimator.observe(position = 0, bytes = id3.copyOf(7), length = length)
    estimator.observe(position = 4, bytes = id3.copyOfRange(4, 10), length = length)
    var position = start
    repeat(7) { index ->
      val frame = mp3TestFrames(count = 1, padded = index % 2 == 0)
      estimator.observe(position = position, bytes = frame, length = length)
      estimator.observe(position = position, bytes = frame, length = length)
      position += frame.size
    }
    val last = mp3TestFrames(1)
    estimator.observe(position = position, bytes = last.copyOf(2), length = length)
    estimator.observe(
      position = position + 2,
      bytes = last.copyOfRange(2, last.lastIndex),
      length = length,
    )
    assertThat(estimator.durationMillis).isNull()
    estimator.observe(position = position + last.lastIndex, bytes = byteArrayOf(0), length = length)
    assertThat(estimator.durationMillis).isEqualTo(1_000_000L)
  }

  @Test
  fun `only a usable delivered length enables the sampled estimate`() {
    val estimator = Mp3DurationEstimator()
    val bytes = mp3TestFrames(12)
    estimator.observe(position = 0, bytes = bytes, length = null)
    assertThat(estimator.durationMillis).isNull()
    estimator.observe(position = 0, bytes = byteArrayOf(), length = 16_000_000)
    assertThat(estimator.durationMillis).isEqualTo(1_000_000L)
    for (length in listOf(null, 0L, 100L, Long.MAX_VALUE)) {
      estimator.observe(position = 0, bytes = byteArrayOf(), length = length)
      assertThat(estimator.durationMillis).isNull()
    }
    estimator.observe(position = 0, bytes = byteArrayOf(), length = 8_000_000)
    assertThat(estimator.durationMillis).isEqualTo(500_000L)
  }

  @Test
  fun `a confirmed bitrate change after a range seek withdraws the estimate permanently`() {
    val estimator = Mp3DurationEstimator()
    val prefix = mp3TestFrames(8)
    val length = 16_000_000L
    estimator.observe(position = 0, bytes = prefix, length = length)
    assertThat(estimator.durationMillis).isEqualTo(1_000_000L)
    // A read from inside frame data cannot establish MPEG sync from a single apparent header.
    estimator.observe(
      position = 100_000,
      bytes = byteArrayOf(7) + mp3TestFrames(count = 1, bitrateKbps = 160),
      length = length,
    )
    assertThat(estimator.durationMillis).isEqualTo(1_000_000L)
    estimator.observe(position = 200_000, bytes = mp3TestFrames(8), length = length)
    assertThat(estimator.durationMillis).isEqualTo(1_000_000L)
    // The engine now seeks backward into VBR audio and requests one frame at a time.
    var position = 120_000L
    estimator.observe(position = position, bytes = byteArrayOf(7), length = length)
    position++
    repeat(4) {
      val frame = mp3TestFrames(count = 1, bitrateKbps = 160)
      estimator.observe(position = position, bytes = frame, length = length)
      position += frame.size
    }
    assertThat(estimator.durationMillis).isNull()
    estimator.observe(position = 0, bytes = prefix, length = length)
    assertThat(estimator.durationMillis).isNull()
  }

  @Test
  fun `resuming from a checkpoint can supply the initial eight-frame sample`() {
    val estimator = Mp3DurationEstimator()
    val length = 16_000_000L
    estimator.observe(position = 0, bytes = mp3TestFrames(4), length = length)
    val resume = 2_000_000L
    estimator.observe(position = resume, bytes = mp3TestFrames(7), length = length)
    assertThat(estimator.durationMillis).isNull()
    estimator.observe(position = resume + 7 * 384, bytes = mp3TestFrames(1), length = length)
    assertThat(estimator.durationMillis).isEqualTo(1_000_000L)
  }

  @Test
  fun `a trailing ID3v1 tag preserves the estimate and excludes its own size`() {
    val audio = mp3TestFrames(12)
    val bytes = audio + ByteArray(128).apply { "TAG".encodeToByteArray().copyInto(this) }
    val estimator = Mp3DurationEstimator()
    estimator.observe(position = 0, bytes = bytes, length = bytes.size.toLong())
    assertThat(estimator.durationMillis).isEqualTo(audio.size / 16L)
    val withJunk = Mp3DurationEstimator()
    withJunk.observe(position = 0, bytes = bytes, length = bytes.size + 128L)
    assertThat(withJunk.durationMillis).isNull()
  }

  @Test
  fun `indexed MP3s inconsistent frame sizes and other formats supply no bitrate estimate`() {
    val prefix = mp3TestFrames(12)
    val indexed = prefix.copyOf().apply { "Xing".encodeToByteArray().copyInto(this, 36) }
    val variable = mp3TestFrames(5) + mp3TestFrames(count = 8, bitrateKbps = 160)
    val truncated = prefix.copyOf(500) + prefix
    val invalidTag = byteArrayOf(0x49, 0x44, 0x33, 4, 0, 0, -1, 0, 0, 0) + prefix
    val otherFormat = "RIFF".encodeToByteArray() + prefix
    for (bytes in listOf(indexed, variable, truncated, invalidTag, otherFormat)) {
      val estimator = Mp3DurationEstimator()
      estimator.observe(position = 0, bytes = bytes, length = 16_000_000)
      assertThat(estimator.durationMillis).isNull()
    }
  }
}
