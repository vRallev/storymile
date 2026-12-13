package software.ralf.storymile.library.episodes

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocal
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import software.ralf.storymile.coil.PodcastArtwork
import software.ralf.storymile.design.LibraryEpisodeRow
import software.ralf.storymile.episodedetails.EpisodeSharedElement
import software.ralf.storymile.episodedetails.durationText
import software.ralf.storymile.episodedetails.episodeSharedElement
import software.ralf.storymile.library.LocalLibraryHistoryListState
import software.ralf.storymile.library.LocalLibraryQueueListState
import software.ralf.storymile.library.LocalLibrarySavedListState
import software.ralf.storymile.library.impl.episodes.generated.resources.Res
import software.ralf.storymile.library.impl.episodes.generated.resources.history_remove
import software.ralf.storymile.library.impl.episodes.generated.resources.library_queue_remove
import software.ralf.storymile.library.impl.episodes.generated.resources.library_saved_remove
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.theme.AppTheme

/** Each list has its own scroll position, accessible removal label and test tags. */
internal enum class EpisodeList(
  val tag: String,
  val remove: StringResource,
  private val scrollState: CompositionLocal<LazyListState?>,
) {
  Queue("library-queue", Res.string.library_queue_remove, LocalLibraryQueueListState),
  Saved("library-saved", Res.string.library_saved_remove, LocalLibrarySavedListState),
  History("library-history", Res.string.history_remove, LocalLibraryHistoryListState);

  /** Use the pager's retained position when rendering inside Library. */
  @Composable fun listState(): LazyListState = scrollState.current ?: rememberLazyListState()
}

/** Shows the same shared elements in every list. Only Queue has a drag handle. */
@Composable
internal fun LibraryEpisodeItem(
  list: EpisodeList,
  details: EpisodeSnapshot,
  index: Int,
  compact: Boolean,
  selected: Boolean?,
  onSelect: () -> Unit,
  onRemove: () -> Unit,
  reorderHandle: (@Composable (Modifier, Color) -> Unit)? = null,
) {
  val tag = list.tag
  LibraryEpisodeRow(
    title = details.episode.title,
    podcastTitle = details.podcastTitle,
    duration = details.episode.durationText(),
    compact = compact,
    selected = selected,
    onClick = onSelect,
    modifier = Modifier.testTag("$tag-episode-$index"),
    titleModifier =
      Modifier.episodeSharedElement(details.episodeKey, EpisodeSharedElement.Title)
        .testTag("$tag-title-$index"),
    subtitleModifier =
      Modifier.episodeSharedElement(details.episodeKey, EpisodeSharedElement.Subtitle)
        .testTag("$tag-subtitle-$index"),
    durationModifier = {
      Modifier.episodeSharedElement(details.episodeKey, EpisodeSharedElement.Duration)
        .testTag("$tag-duration-$index")
    },
    artwork = { size ->
      PodcastArtwork(
        artworkUrl = details.artworkUrl,
        modifier =
          Modifier.episodeSharedElement(details.episodeKey, EpisodeSharedElement.Artwork)
            .testTag("$tag-artwork-$index")
            .then(size),
      )
    },
  ) { metadataColor ->
    Row(verticalAlignment = Alignment.CenterVertically) {
      if (reorderHandle != null) {
        reorderHandle(Modifier.testTag("$tag-reorder-$index"), metadataColor)
        if (!compact) {
          VerticalDivider(
            modifier = Modifier.height(32.dp),
            color = AppTheme.colorScheme.outlineVariant,
          )
        }
      }
      IconButton(
        onClick = onRemove,
        modifier = Modifier.testTag("$tag-remove-$index"),
      ) {
        Icon(
          imageVector = Icons.Filled.Close,
          contentDescription = stringResource(list.remove, details.episode.title),
          tint = metadataColor,
        )
      }
    }
  }
}
