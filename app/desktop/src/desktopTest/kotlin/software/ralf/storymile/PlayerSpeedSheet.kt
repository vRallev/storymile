package software.ralf.storymile

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performSemanticsAction

/** Sets the show's speed in the open sheet, then dismisses it. */
internal fun ComposeUiTest.setSpeedAndDismiss(speed: Float) {
  // Settings can still expose the profile's speed slider behind the player.
  val sheet = hasAnyAncestor(hasTestTag("playback-speed-sheet"))
  onNode(hasContentDescription("Playback speed") and sheet).performSemanticsAction(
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
