package software.ralf.storymile.episodedetails

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject

/** Lets Android suggest share targets for a plain text link. */
@Inject
@ContributesBinding(AppScope::class)
class AndroidEpisodeLinkActions(private val application: Application) : EpisodeLinkActions {
  override fun share(title: String, url: String): Boolean {
    val send =
      Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, title)
        putExtra(Intent.EXTRA_TEXT, url)
      }
    // The application context needs the task flag on the chooser itself.
    val chooser = Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return try {
      application.startActivity(chooser)
      true
    } catch (_: ActivityNotFoundException) {
      false
    } catch (_: SecurityException) {
      false
    }
  }
}
