package software.ralf.storymile.playback

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import software.ralf.storymile.coil.PodcastArtwork
import software.ralf.storymile.playback.PlaybackPresenterImpl.PlayerModel
import software.ralf.storymile.playback.impl.generated.resources.Res
import software.ralf.storymile.playback.impl.generated.resources.chapter_title
import software.ralf.storymile.podcast.EpisodeChapter
import software.ralf.storymile.theme.AppTheme

/** The sheet and the pane share chapter selection and keep their scroll position on resize. */
@Composable
internal fun PlaybackChapters(
  player: PlayerModel,
  listState: LazyListState,
  onChapter: (EpisodeChapter) -> Unit,
  onClose: () -> Unit,
  modifier: Modifier,
) {
  Column(modifier) {
    PlaybackListHeader(panel = PlaybackOptions.Panel.CHAPTERS, onClose = onClose)
    LazyColumn(
      state = listState,
      contentPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 16.dp),
      modifier = Modifier.fillMaxWidth().testTag("playback-chapters-list"),
    ) {
      itemsIndexed(player.chapters) { index, chapter ->
        val current = index == player.activeChapterIndex
        ListItem(
          modifier =
            Modifier.testTag("playback-chapter-$index").clip(AppTheme.shapes.medium).selectable(
              selected = current,
            ) {
              onChapter(chapter)
              onClose()
            },
          colors =
            ListItemDefaults.colors(
              containerColor =
                if (current) AppTheme.colorScheme.primaryContainer else Color.Transparent,
            ),
          leadingContent = {
            PodcastArtwork(
              artworkUrl = chapter.artworkUrl ?: player.artworkUrl,
              modifier = Modifier.size(60.dp),
              thumbnailSize = 60.dp,
            )
          },
          supportingContent = {
            Text(PlaybackControls.time(chapter.start.inWholeSeconds.toInt()).padStart(5, '0'))
          },
          trailingContent = {
            Box(modifier = Modifier.height(60.dp), contentAlignment = Alignment.Center) {
              Icon(
                imageVector = if (current) Icons.Default.GraphicEq else Icons.Default.PlayCircle,
                contentDescription = null,
                modifier = Modifier.size(36.dp),
                tint =
                  if (current) AppTheme.colorScheme.primary
                  else AppTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
              )
            }
          },
        ) {
          Text(
            text = chapter.title ?: stringResource(Res.string.chapter_title, index + 1),
            style = AppTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
  }
}
