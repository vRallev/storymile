package software.ralf.storymile

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction

/** Sets the show's speed in the open sheet, then dismisses it. */
internal fun ComposeUiTest.setSpeedAndDismiss(speed: Float) {
  onNodeWithContentDescription("Playback speed").performSemanticsAction(
    SemanticsActions.SetProgress,
  ) {
    val _ = it(speed)
  }
  dismissSpeedSheet()
}

/** Dismisses the sheet through the drag handle's accessibility action. */
internal fun ComposeUiTest.dismissSpeedSheet() {
  onNode(
      hasAnyAncestor(hasTestTag("playback-speed-sheet")) and
        SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss),
    )
    .performSemanticsAction(SemanticsActions.Dismiss)
}
