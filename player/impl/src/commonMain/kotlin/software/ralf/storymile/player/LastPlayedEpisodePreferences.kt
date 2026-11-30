package software.ralf.storymile.player

import androidx.datastore.core.IOException
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.first
import software.ralf.storymile.podcast.LocalEpisodeId
import software.ralf.storymile.storage.Storage
import software.ralf.storymile.user.UserScope

/** Stores the local queue entry to restore when this profile opens. */
@Inject
@SingleIn(UserScope::class)
class LastPlayedEpisodePreferences(@ForScope(UserScope::class) storage: Storage) {
  private val preferences = storage.preferences("playback")
  private val key = longPreferencesKey("last_played_episode")

  /** Returns null when the profile has no readable selection. */
  suspend fun read(): LocalEpisodeId? =
    try {
      preferences.data.first()[key]?.let { LocalEpisodeId(it) }
    } catch (_: IOException) {
      null
    }

  /** Saves an episode observed playing. A later playback session can retry a failed write. */
  suspend fun write(id: LocalEpisodeId) {
    try {
      preferences.edit { it[key] = id.value }
    } catch (_: IOException) {
      // Keep observing playback if storage is temporarily unavailable.
    }
  }
}
