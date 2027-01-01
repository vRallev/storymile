package software.ralf.storymile.episodedetails

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import org.jetbrains.compose.resources.stringResource
import software.ralf.storymile.design.DownloadedIndicator
import software.ralf.storymile.design.EpisodeProgressBar
import software.ralf.storymile.design.episodeLabelAutoSize
import software.ralf.storymile.episode.details.generated.resources.Res
import software.ralf.storymile.episode.details.generated.resources.episode_in_progress
import software.ralf.storymile.episode.details.generated.resources.episode_now_playing
import software.ralf.storymile.episode.details.generated.resources.episode_played
import software.ralf.storymile.episode.details.generated.resources.minutes_left
import software.ralf.storymile.episode.details.generated.resources.seconds_left
import software.ralf.storymile.player.EpisodeListPlayback
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.theme.AppTheme

/** Read in the presenter tree to supply the active profile's row observations to list models. */
val LocalEpisodeListPlayback = staticCompositionLocalOf<EpisodeListPlayback?> { null }

/**
 * Place below the podcast name in a column. Show the publisher's date above a single line of
 * playback information. Keep [extraLabel] such as a download failure separate from listening time.
 */
@Composable
fun EpisodeListMetadata(
  episode: EpisodeSnapshot,
  playback: EpisodeListPlayback?,
  compact: Boolean,
  color: Color,
  isDownloaded: Boolean = false,
  durationModifier: @Composable () -> Modifier = { Modifier },
  extraLabel: String? = null,
) {
  val metadataStyle = if (compact) AppTheme.typography.bodySmall else AppTheme.typography.bodyMedium
  val published = episode.episode.publishedAt
  val date =
    remember(published) { publicationDateText(publishedAt = published, abbreviated = true) }
  if (date != null) {
    Text(
      text = date,
      style = metadataStyle,
      autoSize = episodeLabelAutoSize(metadataStyle.fontSize),
      color = color,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }

  // Collect only composed rows. Replacing a profile or episode must discard the previous state
  // immediately, even when two feeds use the same source ID.
  val progress = playback?.let {
    key(it, episode) { remember { it.progress(episode) }.collectAsState().value }
  }
  val duration = episode.episode.durationText()
  if (progress != null || duration != null || isDownloaded) {
    Row(
      horizontalArrangement = Arrangement.spacedBy(4.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      if (isDownloaded) {
        DownloadedIndicator()
      }
      if (progress != null) {
        val playing =
          if (progress.isPlaying) stringResource(Res.string.episode_now_playing) else null
        EpisodeProgressBar(
          progress = progress.fraction.takeIf { progress.remaining != null },
          label =
            episodeTimeLeft(remaining = progress.remaining, isCompleted = progress.isCompleted),
          isPlaying = progress.isPlaying,
          isStatusLabel = progress.isCompleted || progress.remaining == null,
          modifier =
            Modifier.align(Alignment.Bottom).semantics {
              if (playing != null) {
                stateDescription = playing
              }
            },
        )
      } else if (duration != null) {
        Text(
          text = duration,
          modifier = durationModifier(),
          style = metadataStyle.copy(textMotion = TextMotion.Animated),
          color = color,
          maxLines = 1,
        )
      }
    }
  }
  if (extraLabel != null) {
    Text(text = extraLabel, style = metadataStyle, color = color)
  }
}

/** Round up partial minutes and seconds. An unknown duration shows "In progress". */
@Composable
fun episodeTimeLeft(remaining: Duration?, isCompleted: Boolean): String {
  return when {
    isCompleted -> stringResource(Res.string.episode_played)
    remaining == null -> stringResource(Res.string.episode_in_progress)
    remaining < 1.minutes ->
      stringResource(Res.string.seconds_left, ceil(remaining / 1.seconds).toLong())
    else -> stringResource(Res.string.minutes_left, ceil(remaining / 1.minutes).toLong())
  }
}
