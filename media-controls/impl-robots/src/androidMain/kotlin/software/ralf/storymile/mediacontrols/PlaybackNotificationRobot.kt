package software.ralf.storymile.mediacontrols

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import androidx.core.os.BundleCompat
import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import software.ralf.app.platform.inject.robot.ContributesRobot
import software.ralf.app.platform.robot.Robot
import software.ralf.storymile.player.Player
import software.ralf.storymile.user.UserScope

/** Read the app's posted notification and send commands through its actual Android token. */
@ContributesRobot(UserScope::class)
class PlaybackNotificationRobot(private val application: Application, private val player: Player) :
  Robot {
  private val manager = checkNotNull(application.getSystemService(NotificationManager::class.java))

  fun seePlaying() {
    val controller = controller()
    val episode = checkNotNull(player.state.value.episode)
    val metadata = checkNotNull(controller.metadata)
    assertThat(metadata.getString(MediaMetadata.METADATA_KEY_TITLE))
      .isEqualTo(episode.episode.title)
    assertThat(metadata.getString(MediaMetadata.METADATA_KEY_ARTIST))
      .isEqualTo(episode.podcastTitle)
    assertThat(controller.playbackState?.state).isEqualTo(PlaybackState.STATE_PLAYING)
  }

  fun pause() = controller().transportControls.pause()

  fun seePaused() {
    assertThat(controller().playbackState?.state).isEqualTo(PlaybackState.STATE_PAUSED)
  }

  fun resume() = controller().transportControls.play()

  fun nextTrack() = controller().transportControls.skipToNext()

  fun previousTrack() = controller().transportControls.skipToPrevious()

  /** Check both the app and the Android session while paused so the clock cannot advance. */
  fun seePosition(positionMillis: Long) {
    assertThat(player.state.value.positionMillis).isEqualTo(positionMillis)
    assertThat(controller().playbackState?.position).isEqualTo(positionMillis)
  }

  fun stop() = controller().transportControls.stop()

  fun seeDismissed() {
    assertThat(tokens()).isEmpty()
  }

  private fun controller() = MediaController(application, tokens().single())

  private fun tokens(): List<MediaSession.Token> =
    manager.activeNotifications.mapNotNull {
      BundleCompat.getParcelable(
        it.notification.extras,
        Notification.EXTRA_MEDIA_SESSION,
        MediaSession.Token::class.java,
      )
    }
}
