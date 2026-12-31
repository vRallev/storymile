package software.ralf.storymile.libraryhistory

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.stringResource
import software.ralf.app.platform.inject.ContributesRenderer
import software.ralf.app.platform.renderer.ComposeRenderer
import software.ralf.storymile.coil.PodcastArtwork
import software.ralf.storymile.design.LibraryEpisodeRow
import software.ralf.storymile.design.ListDivider
import software.ralf.storymile.episodedetails.EpisodeListDetailLayout
import software.ralf.storymile.episodedetails.EpisodeListMetadata
import software.ralf.storymile.episodedetails.EpisodeSharedElement
import software.ralf.storymile.episodedetails.episodeSharedElement
import software.ralf.storymile.library.history.impl.generated.resources.Res
import software.ralf.storymile.library.history.impl.generated.resources.history_remove
import software.ralf.storymile.library.history.impl.generated.resources.history_today
import software.ralf.storymile.library.history.impl.generated.resources.history_yesterday
import software.ralf.storymile.libraryhistory.LibraryHistoryPresenterImpl.ListModel
import software.ralf.storymile.player.EpisodeListPlayback
import software.ralf.storymile.podcast.PlayedEpisode
import software.ralf.storymile.theme.AppTheme

/** Shows episodes under their most recent local play date, with details beside wide lists. */
@ContributesRenderer
class LibraryHistoryRenderer : ComposeRenderer<ListModel>() {
  @Composable
  override fun Compose(model: ListModel, modifier: Modifier) {
    val state = LocalLibraryHistoryListState.current ?: rememberLazyListState()
    EpisodeListDetailLayout(
      loading = model.episodes == null,
      detail = model.preview,
      modifier = modifier,
    ) { listModifier, showSelection ->
      val episodes = model.episodes.orEmpty()
      val zone = remember { TimeZone.currentSystemDefault() }
      val today = currentDay(zone)
      BoxWithConstraints(listModifier) {
        val compact = maxWidth / LocalDensity.current.fontScale < 400.dp
        LazyColumn(
          modifier = Modifier.fillMaxSize().testTag("library-history-list"),
          state = state,
          contentPadding = PaddingValues(vertical = 16.dp),
        ) {
          itemsIndexed(episodes, key = { _, row -> row.episodeId.value }) { index, row ->
            Column(Modifier.animateItem()) {
              // Convert only the dates needed for visible rows and their day boundaries.
              val previous = episodes.getOrNull(index - 1)?.lastPlayedAt
              val heading =
                remember(row.lastPlayedAt, previous, zone) {
                  val date = row.lastPlayedAt.toLocalDateTime(zone).date
                  date.takeUnless { previous?.toLocalDateTime(zone)?.date == it }
                }
              if (heading != null) {
                DayHeading(date = heading, today = today)
              } else {
                ListDivider(Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
              }
              HistoryRow(
                row = row,
                playback = model.playback,
                isDownloaded = row.snapshot.episodeKey in model.downloadedEpisodes,
                index = index,
                compact = compact,
                selected = if (showSelection) model.previewId == row.episodeId else null,
                onClick = { model.onSelect(row.episodeId) },
                onRemove = { model.onRemove(row.episodeId) },
              )
            }
          }
        }
      }
    }
  }

  /** Refresh relative headings at the next local midnight, including on daylight-saving days. */
  @Composable
  private fun currentDay(zone: TimeZone): LocalDate {
    val today by
      produceState(initialValue = Clock.System.now().toLocalDateTime(zone).date, key1 = zone) {
        while (isActive) {
          val now = Clock.System.now()
          val day = now.toLocalDateTime(zone).date
          value = day
          val untilTomorrow = day.plus(1, DateTimeUnit.DAY).atStartOfDayIn(zone) - now
          // Browser rules can map a skipped midnight into the previous day. Recheck after a delay.
          delay(if (untilTomorrow.isPositive()) untilTomorrow else 1.minutes)
        }
      }
    return today
  }

  @Composable
  private fun DayHeading(date: LocalDate, today: LocalDate) {
    val label =
      when (date) {
        today -> stringResource(Res.string.history_today)
        today.minus(1, DateTimeUnit.DAY) -> stringResource(Res.string.history_yesterday)
        else -> date.toString()
      }
    Text(
      text = label,
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp).semantics { heading() },
      style = AppTheme.typography.titleSmall,
      color = AppTheme.colorScheme.primary,
    )
  }

  @Composable
  private fun HistoryRow(
    row: PlayedEpisode,
    playback: EpisodeListPlayback?,
    isDownloaded: Boolean,
    index: Int,
    compact: Boolean,
    selected: Boolean?,
    onClick: () -> Unit,
    onRemove: () -> Unit,
  ) {
    val details = row.snapshot
    LibraryEpisodeRow(
      title = details.episode.title,
      podcastTitle = details.podcastTitle,
      compact = compact,
      selected = selected,
      onClick = onClick,
      modifier = Modifier.testTag("library-history-episode-$index"),
      titleModifier =
        Modifier.episodeSharedElement(details.episodeKey, EpisodeSharedElement.Title)
          .testTag("library-history-title-$index"),
      subtitleModifier =
        Modifier.episodeSharedElement(details.episodeKey, EpisodeSharedElement.Subtitle),
      metadata = { color ->
        EpisodeListMetadata(
          episode = details,
          playback = playback,
          compact = compact,
          color = color,
          isDownloaded = isDownloaded,
          durationModifier = {
            Modifier.episodeSharedElement(details.episodeKey, EpisodeSharedElement.Duration)
          },
        )
      },
      artwork = { size ->
        PodcastArtwork(
          artworkUrl = details.artworkUrl,
          modifier =
            Modifier.episodeSharedElement(details.episodeKey, EpisodeSharedElement.Artwork)
              .then(size),
        )
      },
    ) { color ->
      IconButton(onClick = onRemove, modifier = Modifier.testTag("library-history-remove-$index")) {
        Icon(
          imageVector = Icons.Filled.Close,
          contentDescription = stringResource(Res.string.history_remove, details.episode.title),
          tint = color,
        )
      }
    }
  }
}
