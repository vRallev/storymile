package software.ralf.storymile.mediacontrols

import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import software.ralf.app.platform.inject.metro.ContributesScoped
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.Scoped
import software.ralf.app.platform.scope.coroutine.MainCoroutineDispatcher
import software.ralf.app.platform.scope.coroutine.launch
import software.ralf.storymile.mediacontrols.MediaControls.Command
import software.ralf.storymile.mediacontrols.MediaControls.Metadata
import software.ralf.storymile.player.Player
import software.ralf.storymile.user.UserScope

/** Keeps the system controls available while an episode is selected, including during pauses. */
@SingleIn(UserScope::class)
@ContributesScoped(UserScope::class)
class MediaControlsObserver(
  private val player: Player,
  private val controls: MediaControls,
  @MainCoroutineDispatcher private val mainDispatcher: CoroutineDispatcher,
) : Scoped {
  private var commands: CoroutineScope? = null
  private var metadata: Metadata? = null
  private var playback: Playback? = null

  override fun onEnterScope(scope: Scope) {
    // Native registration can block on the system bus. Only player commands need the UI thread.
    scope.launch { player.state.collect { publish(scope = this, state = it) } }
  }

  @Synchronized
  override fun onExitScope() {
    detach()
  }

  /** Serialize the last native update with teardown, which can run on a different thread. */
  @Synchronized
  private fun publish(scope: CoroutineScope, state: Player.State) {
    if (!scope.isActive) {
      return
    }
    val episode = state.episode
    if (episode == null) {
      detach()
      return
    }
    if (commands == null) {
      // The profile can start closing before the first episode arrives. Use the collector's
      // existing job so we never request a new service from a closing profile.
      val session = scope + mainDispatcher + Job(scope.coroutineContext.job)
      commands = session
      controls.attach { command -> session.launch { handle(command) } }
    }

    val current =
      Metadata(
        title = episode.episode.title,
        show = episode.podcastTitle,
        artworkUrl = episode.artworkUrl,
        durationMillis = state.durationMillis.takeIf { it > 0 },
      )
    if (metadata != current) {
      // Replacing the metadata also resets the system timeline and reloads the artwork.
      controls.setMetadata(current)
      metadata = current
      playback = null
    }

    val position = state.requestedSeekPositionMillis ?: state.positionMillis
    val next =
      Playback(
        // Keep Pause available while the source buffers, as the in-app controls do.
        isPlaying = state.playWhenReady || state.isPlaying,
        second = position / 1_000,
        seekRequestId = state.seekRequestId,
        pendingSeek = state.requestedSeekPositionMillis,
      )
    if (next != playback) {
      controls.setPlayback(isPlaying = next.isPlaying, positionMillis = position)
      playback = next
    }
  }

  /** Cancel queued callbacks before a new queue or profile can take over the media keys. */
  private fun detach() {
    val session = commands ?: return
    session.cancel()
    commands = null
    metadata = null
    playback = null
    controls.detach()
  }

  /**
   * Read the latest selection and pending seek so rapid skips accumulate like the player buttons.
   */
  private fun handle(command: Command) {
    val state = player.state.value
    val episode = state.episode ?: return
    val position = state.requestedSeekPositionMillis ?: state.positionMillis
    val skip = state.skipIntervalSeconds * 1_000L
    when (command) {
      Command.Play -> player.play(episode)
      Command.Pause -> player.pause()
      Command.Toggle -> player.togglePlayback()
      Command.SkipBack -> player.seekTo(position - skip)
      Command.SkipForward -> player.seekTo(position + skip)
      is Command.SeekBy -> player.seekTo(position + command.offsetMillis)
      is Command.SeekTo -> player.seekTo(command.positionMillis)
    }
  }

  /** Correct the system clock once per source second and immediately on a seek or state change. */
  private data class Playback(
    val isPlaying: Boolean,
    val second: Long,
    val seekRequestId: Int,
    val pendingSeek: Long?,
  )
}
