package software.ralf.storymile.episodedetails

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import org.jetbrains.compose.resources.stringResource
import software.ralf.storymile.design.TitleBar
import software.ralf.storymile.episode.details.generated.resources.Res
import software.ralf.storymile.episode.details.generated.resources.episode_details

/** Shows the same navigation controls above a single episode or a pager of episode details. */
@Composable
fun EpisodeDetailsTitleBar(
  onBack: () -> Unit,
  onOpenSettings: (() -> Unit)?,
  modifier: Modifier = Modifier,
) {
  TitleBar(
    title = stringResource(Res.string.episode_details),
    onBack = onBack,
    onOpenSettings = onOpenSettings,
    modifier = modifier,
    backButtonModifier = Modifier.testTag("episode-details-back"),
  )
}
