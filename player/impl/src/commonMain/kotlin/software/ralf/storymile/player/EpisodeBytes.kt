package software.ralf.storymile.player

/** One playback session over an episode's original media bytes. */
interface EpisodeBytes {
  suspend fun info(): EpisodeByteInfo

  /** Reads up to [maxBytes] at [position]. Only an empty result signals end of input. */
  suspend fun read(position: Long, maxBytes: Int): ByteArray

  /**
   * Returns a reader over the saved contiguous prefix. It never requests bytes from the network.
   */
  suspend fun cachedPrefix(): EpisodeBytes? = null

  fun close()
}
