package software.ralf.storymile.playback

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import software.ralf.storymile.coil.PodcastArtwork
import software.ralf.storymile.templates.LocalPlaybackTransition

@Composable
internal fun PlaybackArtwork(
  artworkUrl: String?,
  size: Dp,
  thumbnail: Boolean = false,
) {
  val transition = LocalPlaybackTransition.current
  val artworkModifier = Modifier.size(size)
  val cornerSize = if (thumbnail) CornerSize(8.dp) else CornerSize(5)
  val tag = if (thumbnail) "playback-artwork-collapsed" else "playback-artwork-expanded"
  val image: @Composable (Modifier) -> Unit = { imageModifier ->
    PodcastArtwork(
      artworkUrl = artworkUrl,
      modifier = imageModifier.testTag(tag),
      thumbnailSize = if (thumbnail) size else Dp.Unspecified,
      requestSize = if (thumbnail) Dp.Unspecified else size,
    )
  }
  if (transition == null) {
    image(artworkModifier.clip(RoundedCornerShape(cornerSize)))
  } else {
    transition.SharedElement(
      key = "playback-artwork",
      expanded = !thumbnail,
      cornerSize = cornerSize,
      modifier = artworkModifier,
    ) {
      image(Modifier.fillMaxSize())
    }
  }
}
