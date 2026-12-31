package software.ralf.storymile.design

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import software.ralf.storymile.theme.AppTheme

/** Pads the podcast name's click feedback without shifting the text or changing where it wraps. */
@Composable
fun Modifier.podcastLink(
  onClickLabel: String,
  enabled: Boolean = true,
  onClick: () -> Unit,
): Modifier {
  val padding = 2.dp
  return layout { measurable, constraints ->
      // Shared transitions use the text bounds. Extend only the click target into the gap.
      val inset = padding.roundToPx()
      val extra = 2 * inset
      val link = measurable.measure(constraints.offset(horizontal = extra, vertical = extra))
      layout(width = link.width - extra, height = link.height - extra) {
        link.place(x = -inset, y = -inset)
      }
    }
    .clip(AppTheme.shapes.extraSmall)
    .clickable(
      enabled = enabled,
      onClickLabel = onClickLabel,
      role = Role.Button,
      onClick = onClick,
    )
    .padding(padding)
}
