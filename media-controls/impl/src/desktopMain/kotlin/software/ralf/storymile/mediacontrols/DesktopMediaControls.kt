package software.ralf.storymile.mediacontrols

import dev.nucleusframework.media.control.MediaControlEvent
import dev.nucleusframework.media.control.MediaControlService
import dev.nucleusframework.media.control.MediaMetadata
import dev.nucleusframework.media.control.MediaPlaybackState
import dev.nucleusframework.media.control.MediaPlaybackStatus
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import software.ralf.storymile.logging.Logger.Companion.logger
import software.ralf.storymile.mediacontrols.MediaControls.Command
import software.ralf.storymile.mediacontrols.MediaControls.Metadata
import software.ralf.storymile.user.UserScope

/** Adapts the desktop's single native media session to the active profile. */
@SingleIn(UserScope::class)
@ContributesBinding(UserScope::class)
class DesktopMediaControls : MediaControls {
  override fun attach(onCommand: (Command) -> Unit) {
    withService {
      configure(dbusName = "org.mpris.MediaPlayer2.Storymile", displayName = "Storymile")
      attach { event ->
        val command =
          when (event) {
            MediaControlEvent.Play -> Command.Play
            MediaControlEvent.Pause,
            MediaControlEvent.Stop -> Command.Pause
            MediaControlEvent.Toggle -> Command.Toggle
            MediaControlEvent.Next -> Command.SkipForward
            MediaControlEvent.Previous -> Command.SkipBack
            is MediaControlEvent.SeekBy -> Command.SeekBy(event.offsetMs)
            is MediaControlEvent.SetPosition -> Command.SeekTo(event.positionMs)
            else -> null
          }
        if (command != null) {
          onCommand(command)
        }
      }
    }
  }

  override fun setMetadata(metadata: Metadata) {
    withService {
      setMetadata(
        MediaMetadata(
          title = metadata.title,
          artist = metadata.show,
          // A feed must not point the system artwork loader at a local file.
          coverUrl =
            metadata.artworkUrl?.takeIf { it.startsWith("https://") || it.startsWith("http://") },
          duration = metadata.durationMillis,
        ),
      )
    }
  }

  override fun setPlayback(isPlaying: Boolean, positionMillis: Long) {
    withService {
      setPlaybackState(
        MediaPlaybackState(
          status = if (isPlaying) MediaPlaybackStatus.PLAYING else MediaPlaybackStatus.PAUSED,
          positionMs = positionMillis,
        ),
      )
    }
  }

  override fun detach() {
    withService {
      try {
        setPlaybackState(MediaPlaybackState(MediaPlaybackStatus.STOPPED))
      } finally {
        detach()
      }
    }
  }

  /** An unavailable native library or desktop session must not interrupt audio playback. */
  private inline fun withService(block: MediaControlService.() -> Unit) {
    try {
      if (MediaControlService.isAvailable()) {
        MediaControlService.block()
      }
    } catch (error: LinkageError) {
      logger.w(error) { "Could not load desktop media controls" }
    } catch (exception: Exception) {
      logger.w(exception) { "Could not update desktop media controls" }
    }
  }
}
