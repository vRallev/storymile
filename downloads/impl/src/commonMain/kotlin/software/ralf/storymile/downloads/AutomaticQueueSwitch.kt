package software.ralf.storymile.downloads

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import software.ralf.storymile.downloads.impl.generated.resources.Res
import software.ralf.storymile.downloads.impl.generated.resources.downloads_automatic_queue
import software.ralf.storymile.theme.AppTheme

/** Expose one accessible switch with a touch target that includes its label. */
@Composable
internal fun AutomaticQueueSwitch(checked: Boolean, change: (Boolean) -> Unit) {
  Row(
    modifier =
      Modifier.testTag("downloads-automatic-queue")
        .clip(AppTheme.shapes.medium)
        .background(AppTheme.colorScheme.primaryContainer)
        .toggleable(value = checked, role = Role.Switch, onValueChange = change)
        .padding(horizontal = 16.dp, vertical = 4.dp)
        .heightIn(min = 48.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = stringResource(Res.string.downloads_automatic_queue),
      modifier = Modifier.weight(1f),
      style = AppTheme.typography.bodyLarge,
      color = AppTheme.colorScheme.onSurface,
    )
    Switch(checked = checked, onCheckedChange = null)
  }
}
