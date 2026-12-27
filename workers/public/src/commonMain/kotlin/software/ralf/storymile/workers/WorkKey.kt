package software.ralf.storymile.workers

import kotlin.jvm.JvmInline

/**
 * Stable registration name of a [Worker] within its owner. Keep [value] across app updates so
 * previously scheduled work still resolves.
 */
@JvmInline
value class WorkKey(
  /** The worker's Metro string key. */
  val value: String,
) {
  init {
    require(value.isNotBlank())
  }
}
