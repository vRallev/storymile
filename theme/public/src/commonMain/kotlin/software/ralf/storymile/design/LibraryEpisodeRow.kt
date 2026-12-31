package software.ralf.storymile.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.HorizontalAlignmentLine
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import software.ralf.storymile.theme.AppTheme

/**
 * Displays an episode with its artwork and trailing actions. Pass null for [selected] when the row
 * opens a separate destination. Apply the supplied size modifier to [artwork]. Place [metadata]
 * below the podcast name using the supplied foreground color.
 */
@Composable
fun LibraryEpisodeRow(
  title: String,
  podcastTitle: String,
  compact: Boolean,
  selected: Boolean?,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  titleModifier: Modifier = Modifier,
  subtitleModifier: Modifier = Modifier,
  metadata: @Composable (Color) -> Unit,
  artwork: @Composable (Modifier) -> Unit,
  actions: @Composable (Color) -> Unit,
) {
  val titleStyle = if (compact) AppTheme.typography.titleSmall else AppTheme.typography.titleMedium
  val metadataStyle = if (compact) AppTheme.typography.bodySmall else AppTheme.typography.bodyMedium
  val metadataColor =
    if (selected == true) {
      AppTheme.colorScheme.onSecondaryContainer
    } else {
      AppTheme.colorScheme.onSurfaceVariant
    }
  Surface(
    onClick = onClick,
    modifier =
      (if (selected == null) modifier else modifier.semantics { this.selected = selected })
        .fillMaxWidth(),
    shape = AppTheme.shapes.medium,
    color = if (selected == true) AppTheme.colorScheme.secondaryContainer else Color.Transparent,
  ) {
    Row(
      modifier = Modifier.padding(8.dp),
      horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      EpisodeArtworkAndDetails(
        artworkSize = if (compact) 64.dp else 88.dp,
        artwork = artwork,
        spacing = 2.dp,
      ) { titleLayout ->
        Text(
          text = title,
          modifier = titleModifier.then(titleLayout),
          style = titleStyle.copy(textMotion = TextMotion.Animated),
          fontWeight = FontWeight.SemiBold,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = podcastTitle,
          modifier = subtitleModifier,
          style = metadataStyle.copy(textMotion = TextMotion.Animated),
          color = metadataColor,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        metadata(metadataColor)
      }
      actions(metadataColor)
    }
  }
}

/** Only the title can publish this line. Other text in the column can wrap independently. */
private val WrappedTitleBottom = HorizontalAlignmentLine(::maxOf)

// Measure the rendered title so resizing and font scaling change alignment in the same layout pass.
private val titleLayoutModifier = Modifier.layout { measurable, constraints ->
  val title = measurable.measure(constraints)
  val lines: Map<AlignmentLine, Int> =
    if (title[FirstBaseline] != title[LastBaseline]) {
      mapOf(WrappedTitleBottom to title.height)
    } else {
      emptyMap()
    }
  layout(width = title.width, height = title.height, alignmentLines = lines) {
    title.place(x = 0, y = 0)
  }
}

/**
 * Align [artwork] with the progress bar for single-line titles. Center it for wrapped titles or
 * rows without a bar. Apply the [artwork] modifier to the cover and the [details] modifier to the
 * episode title.
 */
@Composable
fun RowScope.EpisodeArtworkAndDetails(
  artworkSize: Dp,
  artwork: @Composable (Modifier) -> Unit,
  spacing: Dp,
  details: @Composable (titleLayout: Modifier) -> Unit,
) {
  val artworkHeight = with(LocalDensity.current) { artworkSize.roundToPx() }
  artwork(Modifier.size(artworkSize).alignBy { it.measuredHeight })
  Column(
    modifier =
      Modifier.weight(1f).alignBy {
        val bottom = it[EpisodeProgressBottom]
        if (
          bottom == AlignmentLine.Unspecified || it[WrappedTitleBottom] != AlignmentLine.Unspecified
        ) {
          // The bottom of a centered cover is half its height below the text midpoint.
          (it.measuredHeight + artworkHeight) / 2
        } else {
          bottom
        }
      },
    verticalArrangement = Arrangement.spacedBy(spacing),
  ) {
    details(titleLayoutModifier)
  }
}
