package software.ralf.storymile.playback

import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import software.ralf.storymile.playback.PlaybackIconPainter.Glyph

@Composable
internal fun PlayPauseIcon(
  glyph: Glyph,
  contentDescription: String,
  modifier: Modifier = Modifier,
) {
  val painter = remember { PlaybackIconPainter(glyph) }
  LaunchedEffect(glyph) { painter.animateTo(glyph) }
  Icon(painter = painter, contentDescription = contentDescription, modifier = modifier)
}
