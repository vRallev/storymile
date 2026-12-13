package software.ralf.storymile.login

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import org.jetbrains.compose.resources.stringResource
import software.ralf.app.platform.inject.ContributesRenderer
import software.ralf.app.platform.renderer.ComposeRenderer
import software.ralf.storymile.login.SignOutPresenterImpl.Dialog
import software.ralf.storymile.login.SignOutPresenterImpl.Status
import software.ralf.storymile.login.impl.generated.resources.Res
import software.ralf.storymile.login.impl.generated.resources.cancel
import software.ralf.storymile.login.impl.generated.resources.sign_out_delete_data
import software.ralf.storymile.login.impl.generated.resources.sign_out_description
import software.ralf.storymile.login.impl.generated.resources.sign_out_keep_data
import software.ralf.storymile.login.impl.generated.resources.sign_out_title
import software.ralf.storymile.login.impl.generated.resources.sign_out_wipe_failed
import software.ralf.storymile.login.impl.generated.resources.sign_out_wiping
import software.ralf.storymile.theme.AppTheme

@ContributesRenderer
class SignOutDialogRenderer : ComposeRenderer<Dialog>() {
  @Composable
  override fun Compose(model: Dialog, modifier: Modifier) {
    val canAct = model.status != Status.WIPING
    AlertDialog(
      onDismissRequest = model.onDismiss,
      modifier = modifier,
      title = { Text(stringResource(Res.string.sign_out_title)) },
      text = {
        // Measure all messages so changing status cannot move the dialog or its buttons.
        Box {
          val hidden = Modifier.alpha(0f).clearAndSetSemantics {}
          Status.entries.forEach { status ->
            val message =
              when (status) {
                Status.CONFIRM -> Res.string.sign_out_description
                Status.WIPING -> Res.string.sign_out_wiping
                Status.FAILED -> Res.string.sign_out_wipe_failed
              }
            Text(
              text = stringResource(message),
              modifier = if (status == model.status) Modifier else hidden,
            )
          }
        }
      },
      confirmButton = {
        Column(horizontalAlignment = Alignment.End) {
          Button(
            onClick = model.onKeepData,
            modifier = Modifier.testTag("sign-out-keep-data"),
            enabled = canAct,
          ) {
            Text(stringResource(Res.string.sign_out_keep_data))
          }
          TextButton(
            onClick = model.onDeleteData,
            modifier = Modifier.testTag("sign-out-delete-data"),
            enabled = canAct,
            colors = ButtonDefaults.textButtonColors(contentColor = AppTheme.colorScheme.error),
          ) {
            Text(stringResource(Res.string.sign_out_delete_data))
          }
          TextButton(onClick = model.onDismiss, enabled = canAct) {
            Text(stringResource(Res.string.cancel))
          }
        }
      },
    )
  }
}
