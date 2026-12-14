package software.ralf.storymile.playback

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity

/** Keep excess motion at the top of the list from dragging Now Playing or the queue sheet down. */
internal object PlaybackListOverscroll : NestedScrollConnection {
  override fun onPostScroll(
    consumed: Offset,
    available: Offset,
    source: NestedScrollSource,
  ): Offset = Offset(x = 0f, y = available.y.coerceAtLeast(0f))

  override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
    Velocity(x = 0f, y = available.y.coerceAtLeast(0f))
}
