package software.ralf.storymile

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.plus
import software.ralf.app.platform.scope.coroutine.MainCoroutineDispatcher
import software.ralf.storymile.player.PlaybackPreferences
import software.ralf.storymile.player.Player
import software.ralf.storymile.player.PlayerImpl
import software.ralf.storymile.player.testing.PreviewTestPlayer
import software.ralf.storymile.user.UserScope

/** Supplies controlled audio state without opening an audio device. */
@SingleIn(UserScope::class)
@ContributesBinding(UserScope::class, binding = binding<Player>(), replaces = [PlayerImpl::class])
class TestPlayer(
  playbackPreferences: PlaybackPreferences,
  @ForScope(UserScope::class) coroutineScope: CoroutineScope,
  @MainCoroutineDispatcher mainDispatcher: CoroutineDispatcher,
) :
  PreviewTestPlayer(
    playbackPreferences = playbackPreferences,
    coroutineScope = coroutineScope + mainDispatcher,
  )
