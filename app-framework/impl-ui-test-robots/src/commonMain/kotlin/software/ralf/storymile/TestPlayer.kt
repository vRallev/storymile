package software.ralf.storymile

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.plus
import software.ralf.app.platform.scope.coroutine.MainCoroutineDispatcher
import software.ralf.storymile.player.PlaybackSpeedPreferences
import software.ralf.storymile.player.Player
import software.ralf.storymile.player.PlayerImpl
import software.ralf.storymile.player.testing.PreviewTestPlayer
import software.ralf.storymile.user.UserScope

/** Supplies controlled audio state without opening an audio device. */
@SingleIn(UserScope::class)
@ContributesBinding(UserScope::class, binding = binding<Player>(), replaces = [PlayerImpl::class])
class TestPlayer(
  speedPreferences: PlaybackSpeedPreferences,
  @ForScope(UserScope::class) coroutineScope: CoroutineScope,
  @MainCoroutineDispatcher mainDispatcher: CoroutineDispatcher,
) :
  PreviewTestPlayer(
    speedPreferences = speedPreferences,
    coroutineScope = coroutineScope + mainDispatcher,
  )
