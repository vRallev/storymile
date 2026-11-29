package software.ralf.storymile.design

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Crossfades between action icons. The parent control supplies the size and accessibility label.
 */
@Composable
fun CrossfadeIcon(imageVector: ImageVector, modifier: Modifier) {
  Crossfade(
    targetState = imageVector,
    modifier = modifier,
    animationSpec = tween(durationMillis = 120),
    label = "Action icon",
  ) { icon ->
    Icon(imageVector = icon, contentDescription = null, modifier = Modifier.fillMaxSize())
  }
}
