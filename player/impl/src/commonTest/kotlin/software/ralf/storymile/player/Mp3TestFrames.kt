package software.ralf.storymile.player

/** MPEG-1 Layer III frames at 48 kHz for testing duration and byte-range handling. */
internal fun mp3TestFrames(count: Int, bitrateKbps: Int = 128, padded: Boolean = false): ByteArray {
  val rate =
    when (bitrateKbps) {
      128 -> 0x94
      160 -> 0xa4
      else -> error("Unsupported test bitrate: $bitrateKbps")
    }
  val padding = if (padded) 1 else 0
  val size = 3 * bitrateKbps + padding
  val header = byteArrayOf(0xff.toByte(), 0xfb.toByte(), (rate + 2 * padding).toByte(), 0)
  return ByteArray(count * size).also { bytes ->
    for (offset in bytes.indices step size) {
      header.copyInto(bytes, destinationOffset = offset)
    }
  }
}
