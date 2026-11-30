package software.ralf.storymile.player

import androidx.datastore.core.IOException
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import software.ralf.storymile.podcast.LocalEpisodeId
import software.ralf.storymile.storage.Storage
import software.ralf.storymile.user.UserScope

/** Remembers which queue entry to select when this profile next opens. */
@Inject
class LastPlayedEpisode(
  @ForScope(UserScope::class) storage: Storage,
  @ForScope(UserScope::class) coroutineScope: CoroutineScope,
) {
  private val preferences = storage.preferences("playback")
  private val key = longPreferencesKey("last_played_episode")
  private val starts = Channel<LocalEpisodeId>(Channel.CONFLATED)

  init {
    // Serialize writes so a slow write cannot replace a newer selection.
    coroutineScope.launch {
      for (id in starts) {
        try {
          preferences.edit { it[key] = id.value }
        } catch (_: IOException) {
          // A later episode start can retry the write.
        }
      }
    }
  }

  /** Returns null when the profile has no readable selection. */
  suspend fun read(): LocalEpisodeId? =
    try {
      preferences.data.first()[key]?.let { LocalEpisodeId(it) }
    } catch (_: IOException) {
      null
    }

  /** Records a successful play request even while the audio is still preparing. */
  fun onEpisodeStarted(id: LocalEpisodeId) {
    starts.trySend(id)
  }
}
