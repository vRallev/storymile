package software.ralf.storymile.design

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.OfflinePin
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import software.ralf.storymile.theme.AppTheme
import software.ralf.storymile.theme.generated.resources.Res
import software.ralf.storymile.theme.generated.resources.downloaded

/** Marks an episode that can play offline without adding an action to the row. */
@Composable
fun DownloadedIndicator(modifier: Modifier = Modifier) {
  Icon(
    imageVector = Icons.Filled.OfflinePin,
    contentDescription = stringResource(Res.string.downloaded),
    tint = AppTheme.colorScheme.primary,
    modifier = modifier.size(16.dp),
  )
}
