package software.ralf.storymile.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Samples the bytes a player already requests from one episode, including reads after a seek. */
internal class EstimatingEpisodeBytes(private val delegate: EpisodeBytes) :
  EpisodeBytes by delegate {
  val estimatedDurationMillis: StateFlow<Long?>
    field = MutableStateFlow<Long?>(null)

  private val estimator = Mp3DurationEstimator()
  private val lock = Mutex()
  private var length: Long? = null

  override suspend fun info(): EpisodeByteInfo = lock.withLock {
    val info = delegate.info()
    if (length != info.length) {
      length = info.length
      // A reader can discover the full length after it has already delivered the first frames.
      observe(position = 0, bytes = byteArrayOf())
    }
    info
  }

  override suspend fun read(position: Long, maxBytes: Int): ByteArray = lock.withLock {
    val bytes = delegate.read(position = position, maxBytes = maxBytes)
    observe(position = position, bytes = bytes)
    bytes
  }

  private fun observe(position: Long, bytes: ByteArray) {
    estimator.observe(position = position, bytes = bytes, length = length)
    estimatedDurationMillis.value = estimator.durationMillis
  }
}
