package software.ralf.storymile.player

import dev.zacsweers.metro.SingleIn
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineStart
import software.ralf.app.platform.inject.metro.ContributesScoped
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.Scoped
import software.ralf.app.platform.scope.coroutine.launch
import software.ralf.storymile.podcast.EpisodeProgress
import software.ralf.storymile.podcast.EpisodeProgressRepository
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.progress
import software.ralf.storymile.user.UserScope

/** Saves observed playback progress for the current profile's queue. */
@SingleIn(UserScope::class)
@ContributesScoped(UserScope::class)
class EpisodeProgressRecorder(
  private val player: Player,
  private val repository: EpisodeProgressRepository,
) : Scoped {
  override fun onEnterScope(scope: Scope) {
    scope.launch(start = CoroutineStart.UNDISPATCHED) {
      var recording: Recording? = null
      player.updates.collect { state ->
        val episode = state.episode
        val id = state.localEpisodeId
        if (id != recording?.latest?.episodeId) {
          // A switch can expose the next episode before the outgoing one reports a final position.
          recording?.save()
          recording =
            if (episode != null && id != null) {
              // A queued update can outlive the queue row. The snapshot still identifies it.
              val saved =
                repository.progress(episode)?.takeIf { it.episodeId == id }
                  ?: EpisodeProgress(episodeId = id, position = Duration.ZERO, isCompleted = false)
              Recording(episode = episode, saved = saved, settledSeekId = state.seekRequestId)
            } else {
              null
            }
        }
        if (episode != null) {
          recording?.observe(episode, state)
        }
      }
    }
  }

  /** Tracks the latest confirmed position between writes, including after a feed GUID changes. */
  private inner class Recording(
    private var episode: EpisodeSnapshot,
    private var saved: EpisodeProgress,
    private var settledSeekId: Int?,
  ) {
    var latest = saved
      private set

    fun observe(episode: EpisodeSnapshot, state: Player.State) {
      this.episode = episode
      if (state.error != null) {
        save()
        return
      }
      // Desktop can acknowledge a seek before it has decoded through the requested position.
      if (!state.isPositionConfirmed) {
        settledSeekId = null
        return
      }
      // A passive selection can show zero for a completed episode before playback starts.
      if (!state.isReady && !state.isPlaying && !state.isComplete) {
        return
      }

      val seekApplied = settledSeekId != state.seekRequestId
      settledSeekId = state.seekRequestId
      val position = state.positionMillis.coerceAtLeast(0).milliseconds
      latest =
        latest.copy(position = position, isCompleted = isCompleted(state, position, seekApplied))

      val paused = !state.isPlaying && !state.playWhenReady
      if (
        state.isComplete ||
          latest.isCompleted != saved.isCompleted ||
          paused ||
          seekApplied ||
          position - saved.position >= 5.seconds
      ) {
        save()
      }
    }

    /** A confirmed rewind can reopen the episode even while paused. */
    private fun isCompleted(
      state: Player.State,
      position: Duration,
      seekApplied: Boolean,
    ): Boolean {
      return when {
        state.isComplete -> true
        state.inCompletionWindow ->
          latest.isCompleted || state.isPlaying || seekApplied || position > latest.position
        position < latest.position -> false
        else -> latest.isCompleted
      }
    }

    fun save() {
      if (latest != saved) {
        repository.saveProgress(episode = episode, progress = latest)
        saved = latest
      }
    }
  }
}

/** An estimated duration cannot mark an episode complete. */
internal val Player.State.inCompletionWindow: Boolean
  get() =
    !isDurationEstimated &&
      durationMillis > 0 &&
      durationMillis.milliseconds - positionMillis.coerceAtLeast(0).milliseconds <= 15.seconds
