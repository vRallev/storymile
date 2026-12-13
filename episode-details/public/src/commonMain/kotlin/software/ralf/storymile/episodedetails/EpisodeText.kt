package software.ralf.storymile.episodedetails

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import software.ralf.storymile.podcast.PodcastEpisode
import software.ralf.storymile.util.HtmlDescription

/** Plain text for the visible row or details screen. Empty when the feed omits a description. */
@Composable
fun PodcastEpisode.descriptionText(): String =
  remember(description) { HtmlDescription.plainText(description).orEmpty() }

/** Minutes and seconds with hours when needed. Null when the feed omits the duration. */
@Composable
fun PodcastEpisode.durationText(): String? =
  remember(duration) {
    duration?.toComponents { hours, minutes, seconds, _ ->
      if (hours > 0) {
        "$hours:${minutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}"
      } else {
        "$minutes:${seconds.toString().padStart(2, '0')}"
      }
    }
  }
