package software.ralf.storymile.episodedetails

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import java.awt.Desktop
import java.awt.HeadlessException
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import software.ralf.storymile.episodedetails.EpisodeLinkActions.CopyResult

/** Opens an unsent draft in the default mail app on desktops that support mail links. */
@Inject
@ContributesBinding(AppScope::class)
class DesktopEpisodeLinkActions : EpisodeLinkActions {
  override fun share(title: String, url: String): Boolean {
    if (!Desktop.isDesktopSupported()) {
      return false
    }
    // Keep publisher text on a single subject line and out of the other mail fields.
    val subject = title.lineSequence().joinToString(" ")
    val draft = URI.create("mailto:?subject=${encode(subject)}&body=${encode(url)}")
    return try {
      Desktop.getDesktop().mail(draft)
      true
    } catch (_: UnsupportedOperationException) {
      false
    } catch (_: IOException) {
      false
    }
  }

  override suspend fun copy(url: String): CopyResult =
    try {
      Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(url), null)
      CopyResult.COPIED
    } catch (_: HeadlessException) {
      CopyResult.FAILED
    } catch (_: IllegalStateException) {
      // The system clipboard can be busy in another application.
      CopyResult.FAILED
    }

  /** Mail clients expect escaped spaces instead of the form encoding's plus sign. */
  private fun encode(value: String): String =
    URLEncoder.encode(value, Charsets.UTF_8).replace(oldValue = "+", newValue = "%20")
}
