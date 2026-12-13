package software.ralf.storymile.design

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** True when this width fits a list and detail pane at the current [fontScale]. */
fun Dp.supportsListDetailPanes(fontScale: Float): Boolean = this / fontScale >= 760.dp
