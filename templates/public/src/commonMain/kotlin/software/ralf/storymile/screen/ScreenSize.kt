package software.ralf.storymile.screen

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified

/** The current app window. Rotation preserves the category. */
data class ScreenSize(
  /** Window width in density-independent pixels. */
  val width: Dp,
  /** Window height in density-independent pixels. */
  val height: Dp,
) {
  init {
    require(width.isSpecified && height.isSpecified) { "Window dimensions must be specified." }
  }

  private val shortSide = minOf(width, height)

  /** The shorter side selects a tablet layout at 600 dp and a large tablet at 840 dp. */
  val category: Category =
    when {
      shortSide < 600.dp -> Category.PHONE
      shortSide < 840.dp -> Category.TABLET_SMALL
      else -> Category.TABLET_LARGE
    }

  /** Square windows use portrait orientation. */
  val orientation: Orientation = if (width > height) Orientation.LANDSCAPE else Orientation.PORTRAIT

  /** Defaults for renderers without window measurements. */
  companion object {
    /** Initial size before the first measurement. */
    val Zero = ScreenSize(width = 0.dp, height = 0.dp)
  }

  /** Adaptive window categories, independent of rotation. */
  enum class Category {
    /** The shorter side is less than 600 dp. */
    PHONE,

    /** The shorter side is at least 600 dp and less than 840 dp. */
    TABLET_SMALL,

    /** The shorter side is at least 840 dp. */
    TABLET_LARGE,
  }

  /** Orientation of the app window, including freely resizable windows. */
  enum class Orientation {
    /** The window is taller than it is wide, or square. */
    PORTRAIT,

    /** The window is wider than it is tall. */
    LANDSCAPE,
  }
}
