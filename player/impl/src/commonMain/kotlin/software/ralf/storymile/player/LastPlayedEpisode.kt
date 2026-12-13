package software.ralf.storymile.player

import androidx.datastore.core.IOException
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import software.ralf.app.platform.inject.metro.ContributesScoped
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.Scoped
import software.ralf.app.platform.scope.coroutine.launch
import software.ralf.storymile.podcast.LocalEpisodeId
import software.ralf.storymile.storage.Storage
import software.ralf.storymile.user.UserScope

/** Remembers the last queue entry the transport reported playing for this profile. */
@SingleIn(UserScope::class)
@ContributesScoped(UserScope::class)
class LastPlayedEpisode(
  private val player: Lazy<Player>,
  @ForScope(UserScope::class) storage: Storage,
) : Scoped {
  private val preferences = storage.preferences("playback")
  private val key = longPreferencesKey("last_played_episode")

  override fun onEnterScope(scope: Scope) {
    scope.launch(start = CoroutineStart.UNDISPATCHED) {
      // The player also reads this preference on startup. Resolve it after construction.
      player.value.updates
        .map { state -> state.localEpisodeId.takeIf { state.isPlaying } }
        .distinctUntilChanged()
        .filterNotNull()
        .collect { write(it) }
    }
  }

  /** Returns null when the profile has no readable selection. */
  suspend fun read(): LocalEpisodeId? =
    try {
      preferences.data.first()[key]?.let { LocalEpisodeId(it) }
    } catch (_: IOException) {
      null
    }

  private suspend fun write(id: LocalEpisodeId) {
    try {
      preferences.edit { it[key] = id.value }
    } catch (_: IOException) {
      // Keep observing playback if storage is temporarily unavailable.
    }
  }
}
