package software.ralf.storymile.mediacontrols

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import software.ralf.app.platform.inject.metro.ContributesScoped
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.Scoped
import software.ralf.app.platform.scope.coroutine.MainCoroutineDispatcher
import software.ralf.app.platform.scope.coroutine.launch
import software.ralf.storymile.player.Player
import software.ralf.storymile.user.UserScope

/** Connects the profile's existing player to Android when the listener starts playback. */
@SingleIn(UserScope::class)
@ContributesScoped(UserScope::class)
class PlaybackServiceConnection(
  private val application: Application,
  private val player: Player,
  @MainCoroutineDispatcher private val mainDispatcher: CoroutineDispatcher,
) : Scoped {
  override fun onEnterScope(scope: Scope) {
    scope.launch(mainDispatcher) {
      while (isActive) {
        val initial = player.state.first { it.requestsPlayback }
        val observation = bind(owner = this, initial = initial) ?: return@launch
        // Pause and autoplay belong to the same session. Only bind again after dismissal.
        observation.join()
      }
    }
  }

  /** Keep the service bound until Media3 starts it, even if Pause arrives during connection. */
  private suspend fun bind(owner: CoroutineScope, initial: Player.State): Job? {
    val connected = CompletableDeferred<PlaybackService.LocalBinder>()
    val connection =
      object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
          connected.complete(service as PlaybackService.LocalBinder)
        }

        override fun onServiceDisconnected(name: ComponentName) = Unit
      }
    val intent = Intent(application, PlaybackService::class.java)
    return try {
      if (!application.bindService(intent, connection, Context.BIND_AUTO_CREATE)) {
        return null
      }
      connected.await().connect(player = player, owner = owner, initial = initial)
    } finally {
      application.unbindService(connection)
    }
  }
}
