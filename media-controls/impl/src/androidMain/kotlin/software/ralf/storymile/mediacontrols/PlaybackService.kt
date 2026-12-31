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
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import software.ralf.app.platform.scope.di.metro.metroDependencyGraph
import software.ralf.storymile.media.controls.impl.R
import software.ralf.storymile.player.Player
import software.ralf.storymile.util.ReadyRootScopeProvider

/** Owns the Android session. Media3 promotes playback and manages its paused foreground timeout. */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
  private var started = CompletableDeferred<Unit>()
  private lateinit var session: MediaLibrarySession
  private lateinit var adapter: SessionPlayer
  private lateinit var callback: CarSessionCallback
  private var observation: Job? = null

  override fun onCreate() {
    super.onCreate()
    setMediaNotificationProvider(
      DefaultMediaNotificationProvider.Builder(this)
        .setChannelId("episode_playback")
        .build()
        .apply { setSmallIcon(R.drawable.ic_playback) },
    )
    val artwork = SessionArtwork(context = application, scope = lifecycleScope)
    adapter = SessionPlayer(artwork) { observation?.cancel() }
    callback = CarSessionCallback(scope = lifecycleScope, adapter = adapter)
    // Android caches the legacy browser binder. Keep its session valid even between episodes.
    session = createSession(artwork)
    addSession(session)
    lifecycleScope.launch {
      val root = (application as ReadyRootScopeProvider).awaitRootScope()
      val users = root.metroDependencyGraph<MediaProfile.Graph>().userManager
      users.userSession.collectLatest { user ->
        val profile = MediaProfile(application = application, user = user, artwork = artwork)
        adapter.attach(profile)
        try {
          // Phone playback alone must not subscribe to every followed show.
          callback.browsing.collectLatest { browsing ->
            if (browsing) {
              profile.catalog.observe(session)
            }
          }
        } finally {
          observation?.cancel()
          adapter.attach(null)
          artwork.clear()
          if (lifecycleScope.isActive) {
            // Reads now wait for the next profile, even if a car leaves a show open.
            profile.catalog.invalidate(session)
          }
        }
      }
    }
  }

  override fun onBind(intent: Intent?): IBinder? {
    val controller = super.onBind(intent)
    return if (intent?.action == null) LocalBinder() else controller
  }

  override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession =
    session

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    super.onStartCommand(intent, flags, startId)
    started.complete(Unit)
    // Process death restores a paused selection. Wait for another Play before starting a service.
    return START_NOT_STICKY
  }

  override fun onDestroy() {
    observation?.cancel()
    session.release()
    adapter.release()
    super.onDestroy()
  }

  private fun createSession(artwork: SessionArtwork): MediaLibrarySession =
    MediaLibrarySession.Builder(this, adapter, callback)
      // The service supervisor isolates a failed artwork request from playback.
      .setBitmapLoader(artwork)
      .setShowPlayButtonIfPlaybackIsSuppressed(false)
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

  private fun connectPlayer(player: Player, owner: CoroutineScope, initial: Player.State): Job {
    adapter.showPlayback(true)

    // Use the profile's main-thread scope so deletion releases a paused session as well.
    return owner
      .launch(start = CoroutineStart.UNDISPATCHED) {
        val lifetime = PlaybackSession(initial)
        val buttons = launch {
          val intervals = player.state.map { it.skipIntervalSeconds }.distinctUntilChanged()
          combine(intervals, callback.browsing) { seconds, browsing ->
              skipButtons(seconds = seconds, browsing = browsing)
            }
            .collect { session.setMediaButtonPreferences(it) }
        }
        try {
          player.state.takeWhile { lifetime.accepts(it) }.collect { adapter.refresh() }
        } finally {
          buttons.cancel()
          val current = adapter.profile.value?.player
          if (current == null || current === player) {
            adapter.showPlayback(false)
            started.complete(Unit)
            started = CompletableDeferred()
            stopSelf()
          }
        }
      }
      .also { observation = it }
  }

  /** Media3 has numbered icons for the shorter intervals and generic icons for a minute. */
  private fun skipButtons(seconds: Int, browsing: Boolean): List<CommandButton> {
    val (back, forward) =
      when (seconds) {
        5 -> CommandButton.ICON_SKIP_BACK_5 to CommandButton.ICON_SKIP_FORWARD_5
        10 -> CommandButton.ICON_SKIP_BACK_10 to CommandButton.ICON_SKIP_FORWARD_10
        15 -> CommandButton.ICON_SKIP_BACK_15 to CommandButton.ICON_SKIP_FORWARD_15
        30 -> CommandButton.ICON_SKIP_BACK_30 to CommandButton.ICON_SKIP_FORWARD_30
        else -> CommandButton.ICON_SKIP_BACK to CommandButton.ICON_SKIP_FORWARD
      }
    // Filling the primary slots with custom buttons makes Media3 remove the standard track
    // actions. Keep both actions available to car hardware that checks the advertised flags.
    return listOf(
      CommandButton.Builder(back)
        .apply {
          if (browsing) {
            setSlots(CommandButton.SLOT_OVERFLOW)
          }
        }
        .setPlayerCommand(Media3Player.COMMAND_SEEK_BACK)
        .setDisplayName(resources.getQuantityString(R.plurals.playback_skip_back, seconds, seconds))
        .build(),
      CommandButton.Builder(forward)
        .apply {
          if (browsing) {
            setSlots(CommandButton.SLOT_OVERFLOW)
          }
        }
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
      adapter.profile.first { it?.player === player }
      val ready = started
      val job = connectPlayer(player = player, owner = owner, initial = initial)
      ready.await()
      return job
    }
  }
}
