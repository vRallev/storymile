package software.ralf.storymile.episodedetails

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject

/** Uses Web Share where available and opens a mail draft elsewhere. */
@Inject
@ContributesBinding(AppScope::class)
class BrowserEpisodeLinkActions : EpisodeLinkActions {
  override fun share(title: String, url: String): Boolean =
    shareEpisode(title = title.lineSequence().joinToString(" "), url = url)
}

// A cancelled share sheet must not open a second UI.
@JsFun(
  """(title, url) => {
    const draft = () => {
      try {
        location.href = 'mailto:?subject=' + encodeURIComponent(title) + '&body=' + encodeURIComponent(url);
        return true;
      } catch {
        return false;
      }
    };
    try {
      if (!navigator.share) return draft();
      navigator.share({title, url}).catch(error => {
        if (error.name !== 'AbortError') draft();
      });
      return true;
    } catch {
      return draft();
    }
  }""",
)
private external fun shareEpisode(title: String, url: String): Boolean
