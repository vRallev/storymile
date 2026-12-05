package software.ralf.storymile.playback

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import software.ralf.storymile.theme.AppTheme

/** Opens directly to full content height and uses an outline for handle focus. */
@Composable
internal fun PlaybackModalBottomSheet(
  onDismissRequest: () -> Unit,
  modifier: Modifier,
  content: @Composable ColumnScope.() -> Unit,
) {
  val sheetState =
    rememberBottomSheetState(
      initialValue = SheetValue.Hidden,
      enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
  val contentIndication = LocalIndication.current
  val handleIndication = DragHandleFocusOutline(AppTheme.colorScheme.onSurface)
  // Material installs the clickable handle wrapper outside both of the sheet's slots.
  CompositionLocalProvider(LocalIndication provides handleIndication) {
    ModalBottomSheet(
      onDismissRequest = onDismissRequest,
      modifier = modifier,
      sheetState = sheetState,
      containerColor = AppTheme.colorScheme.surfaceContainerLow,
    ) {
      CompositionLocalProvider(LocalIndication provides contentIndication) { content() }
    }
  }
}

/** Draws a focus outline for the handle without a fill for hover, press, or focus. */
private data class DragHandleFocusOutline(val color: Color) : IndicationNodeFactory {
  override fun create(interactionSource: InteractionSource): DelegatableNode =
    OutlineNode(color = color, interactionSource = interactionSource)

  private class OutlineNode(val color: Color, val interactionSource: InteractionSource) :
    Modifier.Node(), DrawModifierNode {
    private var focused = false

    override fun onAttach() {
      coroutineScope.launch {
        interactionSource.interactions.collect { interaction ->
          focused =
            when (interaction) {
              is FocusInteraction.Focus -> true
              is FocusInteraction.Unfocus -> false
              else -> return@collect
            }
          invalidateDraw()
        }
      }
    }

    override fun onDetach() {
      focused = false
    }

    override fun ContentDrawScope.draw() {
      drawContent()
      if (focused) {
        val inset = 1.dp.toPx()
        drawRoundRect(
          color = color,
          topLeft = Offset(x = inset, y = inset),
          size = Size(width = size.width - 2 * inset, height = size.height - 2 * inset),
          cornerRadius = CornerRadius(6.dp.toPx()),
          style = Stroke(width = 2 * inset),
        )
      }
    }
  }
}
