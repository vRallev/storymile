package software.ralf.storymile.mediacontrols

import android.app.PendingIntent
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import androidx.annotation.OptIn
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.Player as Media3Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import software.ralf.storymile.media.controls.impl.R
import software.ralf.storymile.player.Player

/** Owns the Android session. Media3 promotes playback and manages its paused foreground timeout. */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
  private val started = CompletableDeferred<Unit>()
  private var session: MediaSession? = null
  private var observation: Job? = null

  override fun onCreate() {
    super.onCreate()
    setMediaNotificationProvider(
      DefaultMediaNotificationProvider.Builder(this)
        .setChannelId("episode_playback")
        .build()
        .apply { setSmallIcon(R.drawable.ic_playback) },
    )
  }

  override fun onBind(intent: Intent?): IBinder? {
    val controller = super.onBind(intent)
    return if (intent?.action == null) LocalBinder() else controller
  }

  override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    super.onStartCommand(intent, flags, startId)
    started.complete(Unit)
    // Process death restores a paused selection. Wait for another Play before starting a service.
    return START_NOT_STICKY
  }

  override fun onDestroy() {
    observation?.cancel()
    releaseSession()
    super.onDestroy()
  }

  private fun connectPlayer(player: Player, owner: CoroutineScope, initial: Player.State): Job {
    val artwork = SessionArtwork(context = application, scope = lifecycleScope)
    val adapter = SessionPlayer(player = player, artwork = artwork) { observation?.cancel() }
    val controls =
      MediaSession.Builder(this, adapter)
        // The service supervisor isolates a failed artwork request from playback.
        .setBitmapLoader(artwork)
        .setShowPlayButtonIfPlaybackIsSuppressed(false)
        .setMediaButtonPreferences(skipButtons(player.state.value.skipIntervalSeconds))
        .apply {
          packageManager.getLaunchIntentForPackage(packageName)?.let { intent ->
            intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            setSessionActivity(
              PendingIntent.getActivity(
                this@PlaybackService,
                0,
                intent,
                PendingIntent.FLAG_IMMUTABLE,
              ),
            )
          }
        }
        .build()
    session = controls
    addSession(controls)

    // Use the profile's main-thread scope so deletion releases a paused session as well.
    return owner
      .launch(start = CoroutineStart.UNDISPATCHED) {
        val lifetime = PlaybackSession(initial)
        var skip = player.state.value.skipIntervalSeconds
        try {
          player.state
            .takeWhile { lifetime.accepts(it) }
            .collect { state ->
              adapter.refresh()
              if (skip != state.skipIntervalSeconds) {
                skip = state.skipIntervalSeconds
                controls.setMediaButtonPreferences(skipButtons(skip))
              }
            }
        } finally {
          if (session === controls) {
            artwork.clear()
            releaseSession()
            stopSelf()
          }
        }
      }
      .also { observation = it }
  }

  private fun releaseSession() {
    val current = session ?: return
    session = null
    current.release()
    current.player.release()
    // The episode can end or be dismissed before the service reaches the foreground.
    started.complete(Unit)
  }

  /** Media3 has numbered icons for the shorter intervals and generic icons for a minute. */
  private fun skipButtons(seconds: Int): List<CommandButton> {
    val (back, forward) =
      when (seconds) {
        5 -> CommandButton.ICON_SKIP_BACK_5 to CommandButton.ICON_SKIP_FORWARD_5
        10 -> CommandButton.ICON_SKIP_BACK_10 to CommandButton.ICON_SKIP_FORWARD_10
        15 -> CommandButton.ICON_SKIP_BACK_15 to CommandButton.ICON_SKIP_FORWARD_15
        30 -> CommandButton.ICON_SKIP_BACK_30 to CommandButton.ICON_SKIP_FORWARD_30
        else -> CommandButton.ICON_SKIP_BACK to CommandButton.ICON_SKIP_FORWARD
      }
    return listOf(
      CommandButton.Builder(back)
        .setPlayerCommand(Media3Player.COMMAND_SEEK_BACK)
        .setDisplayName(resources.getQuantityString(R.plurals.playback_skip_back, seconds, seconds))
        .build(),
      CommandButton.Builder(forward)
        .setPlayerCommand(Media3Player.COMMAND_SEEK_FORWARD)
        .setDisplayName(
          resources.getQuantityString(R.plurals.playback_skip_forward, seconds, seconds),
        )
        .build(),
    )
  }

  /** The app binds in-process. External controls communicate through the media session token. */
  internal inner class LocalBinder : Binder() {
    suspend fun connect(player: Player, owner: CoroutineScope, initial: Player.State): Job {
      val job = connectPlayer(player = player, owner = owner, initial = initial)
      started.await()
      return job
    }
  }
}
