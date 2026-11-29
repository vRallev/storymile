package software.ralf.storymile.player

import kotlin.math.roundToInt

/** Playback rates supported by the player and its controls. */
object PlaybackSpeed {
  /** Selectable rates in tenths of normal speed, including both endpoints. */
  val tenths: IntRange = 5..20

  /** Rounds a finite multiplier to the nearest supported tenth. */
  fun toTenths(speed: Float): Int = (speed * 10).roundToInt().coerceIn(tenths)

  /** Formats a multiplier with one decimal place and the multiplication sign. */
  fun format(speed: Float): String {
    val value = toTenths(speed)
    return "${value / 10}.${value % 10}×"
  }
}
