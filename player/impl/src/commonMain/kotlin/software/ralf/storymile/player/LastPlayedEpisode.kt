package software.ralf.storymile.player

import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import software.ralf.app.platform.inject.metro.ContributesScoped
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.Scoped
import software.ralf.app.platform.scope.coroutine.launch
import software.ralf.storymile.user.UserScope

/** Remembers the last queue entry the transport reported playing for this profile. */
@SingleIn(UserScope::class)
@ContributesScoped(UserScope::class)
class LastPlayedEpisode(
  private val player: Player,
  private val preferences: LastPlayedEpisodePreferences,
) : Scoped {
  override fun onEnterScope(scope: Scope) {
    scope.launch {
      player.state
        .map { state -> state.localEpisodeId.takeIf { state.isPlaying } }
        .distinctUntilChanged()
        .filterNotNull()
        .collect { preferences.write(it) }
    }
  }
}
