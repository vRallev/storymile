package software.ralf.storymile.player

import software.ralf.storymile.podcast.LocalEpisodeId

/** Restores the last episode this profile started. */
interface LastPlayedEpisodeReader {
  /** Returns null when the profile has no readable selection. */
  suspend fun read(): LocalEpisodeId?
}
