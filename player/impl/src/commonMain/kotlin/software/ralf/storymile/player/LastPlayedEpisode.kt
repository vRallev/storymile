package software.ralf.storymile.player

import androidx.datastore.core.IOException
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import software.ralf.storymile.podcast.LocalEpisodeId
import software.ralf.storymile.storage.Storage
import software.ralf.storymile.user.UserScope

/** Remembers which queue entry to select when this profile next opens. */
@Inject
@SingleIn(UserScope::class)
@ContributesBinding(UserScope::class)
class LastPlayedEpisode(
  playbackUpdates: PlaybackUpdates,
  @ForScope(UserScope::class) storage: Storage,
  @ForScope(UserScope::class) coroutineScope: CoroutineScope,
) : LastPlayedEpisodeReader {
  private val preferences = storage.preferences("playback")
  private val key = longPreferencesKey("last_played_episode")

  init {
    // Serialize writes so a slow write cannot replace a newer selection.
    coroutineScope.launch {
      playbackUpdates.episodeStarts.collect { id ->
        try {
          preferences.edit { it[key] = id.value }
        } catch (_: IOException) {
          // A later episode start can retry the write.
        }
      }
    }
  }

  override suspend fun read(): LocalEpisodeId? =
    try {
      preferences.data.first()[key]?.let { LocalEpisodeId(it) }
    } catch (_: IOException) {
      null
    }
}
