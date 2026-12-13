package software.ralf.storymile.login

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import assertk.assertThat
import assertk.assertions.isEqualTo
import kotlin.test.Test
import software.ralf.storymile.login.SignOutPresenterImpl.Dialog
import software.ralf.storymile.login.SignOutPresenterImpl.Status

class SignOutDialogRendererTest {
  @Test
  fun `dialog keeps its bounds while deleting data and after a failure`() =
    runDesktopComposeUiTest(width = 480, height = 480) {
      val renderer = SignOutDialogRenderer()
      var status by mutableStateOf(Status.CONFIRM)
      setContent {
        renderer.renderCompose(
          model =
            Dialog(
              status = status,
              onKeepData = {},
              onDeleteData = { status = Status.WIPING },
              onDismiss = {},
            ),
          modifier = Modifier.testTag("dialog"),
        )
      }

      val dialog = onNodeWithTag("dialog")
      val bounds = dialog.getUnclippedBoundsInRoot()
      val delete = onNodeWithTag("sign-out-delete-data")
      val deleteBounds = delete.getUnclippedBoundsInRoot()

      delete.performClick()
      onNodeWithText("Signing out and deleting local data…").assertIsDisplayed()
      onNodeWithText("Keep your local data", substring = true).assertDoesNotExist()
      assertThat(dialog.getUnclippedBoundsInRoot()).isEqualTo(bounds)
      assertThat(delete.getUnclippedBoundsInRoot()).isEqualTo(deleteBounds)

      runOnIdle { status = Status.FAILED }
      onNodeWithText("Could not sign out", substring = true).assertIsDisplayed()
      onNodeWithText("Signing out and deleting local data…").assertDoesNotExist()
      assertThat(dialog.getUnclippedBoundsInRoot()).isEqualTo(bounds)
    }
}
