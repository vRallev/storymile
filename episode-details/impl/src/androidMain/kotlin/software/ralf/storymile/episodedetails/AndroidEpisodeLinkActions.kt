package software.ralf.storymile.episodedetails

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Build
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import software.ralf.storymile.episodedetails.EpisodeLinkActions.CopyResult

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

  override suspend fun copy(url: String): CopyResult {
    val clipboard =
      application.getSystemService(ClipboardManager::class.java) ?: return CopyResult.FAILED
    try {
      clipboard.setPrimaryClip(ClipData.newPlainText(null, url))
    } catch (_: SecurityException) {
      return CopyResult.FAILED
    }
    return if (Build.VERSION.SDK_INT >= 33) CopyResult.CONFIRMED_BY_SYSTEM else CopyResult.COPIED
  }
}
