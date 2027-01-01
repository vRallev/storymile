package software.ralf.storymile.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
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
        titleSize = titleStyle.fontSize,
      ) { titleLayout ->
        Text(
          text = title,
          modifier = titleLayout.then(titleModifier),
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

/**
 * Keep the title at the top of [artwork] and the last detail at its bottom. When the details need
 * more space, the parent row centers both children. Apply the title modifier before any shared
 * transition that clips its child.
 */
@Composable
fun RowScope.EpisodeArtworkAndDetails(
  artworkSize: Dp,
  artwork: @Composable (Modifier) -> Unit,
  spacing: Dp,
  titleSize: TextUnit,
  details: @Composable (titleLayout: Modifier) -> Unit,
) {
  artwork(Modifier.size(artworkSize))
  Column(
    modifier = Modifier.weight(1f).heightIn(min = artworkSize),
    verticalArrangement = DetailSpacing(spacing),
  ) {
    details(Modifier.trimTitleLeading(titleSize))
  }
}

/** Reserve the minimum gap during measurement, then distribute any spare height between lines. */
private data class DetailSpacing(override val spacing: Dp) : Arrangement.Vertical {
  override fun Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) {
    // Without metadata, keep the title and podcast name together in the center.
    val arrangement =
      if (sizes.size == 2) Arrangement.spacedBy(spacing, Alignment.CenterVertically)
      else Arrangement.SpaceBetween
    with(arrangement) {
      arrange(totalSize = totalSize, sizes = sizes, outPositions = outPositions)
    }
  }
}

/** Align capital letters with the cover without clipping accents or changing line spacing. */
private fun Modifier.trimTitleLeading(fontSize: TextUnit) = layout { measurable, constraints ->
  val title = measurable.measure(constraints)
  // The first baseline includes leading above the letters. The theme's capitals occupy about
  // three quarters of an em. Keep the original text bounds for taller glyphs.
  val baseline = title[FirstBaseline].coerceIn(minimumValue = 0, maximumValue = title.height)
  val leading = (baseline - (fontSize * 0.75f).roundToPx()).coerceAtLeast(0)
  layout(width = title.width, height = title.height - leading) {
    title.place(x = 0, y = -leading)
  }
}
