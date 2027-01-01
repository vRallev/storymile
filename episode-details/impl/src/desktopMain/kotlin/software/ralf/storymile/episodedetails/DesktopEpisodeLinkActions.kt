package software.ralf.storymile.episodedetails

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import java.awt.Desktop
import java.io.IOException
import java.net.URI
import java.net.URLEncoder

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

  /** Mail clients expect escaped spaces instead of the form encoding's plus sign. */
  private fun encode(value: String): String =
    URLEncoder.encode(value, Charsets.UTF_8).replace(oldValue = "+", newValue = "%20")
}
