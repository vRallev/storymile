package software.ralf.storymile.database

import kotlinx.coroutines.flow.Flow

/** Stores playback speed overrides in the active user's podcast library. */
interface ShowPlaybackSpeedDatabase {
  /** Custom speeds in tenths of normal speed, keyed by feed URL. Missing shows use the default. */
  val showSpeeds: Flow<Map<String, Int>>

  /**
   * Saves [speedTenths] for every episode of [feedUrl], including unfollowed shows. Pass null to
   * remove the override.
   */
  suspend fun setShowSpeed(feedUrl: String, speedTenths: Int?)
}
