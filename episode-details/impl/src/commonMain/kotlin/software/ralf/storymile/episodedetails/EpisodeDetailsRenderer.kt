package software.ralf.storymile.episodedetails

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import software.ralf.app.platform.inject.ContributesRenderer
import software.ralf.app.platform.renderer.ComposeRenderer
import software.ralf.storymile.coil.PodcastArtwork
import software.ralf.storymile.design.CrossfadeIcon
import software.ralf.storymile.downloads.DownloadRepository.Status
import software.ralf.storymile.downloads.EpisodeDownloadAction
import software.ralf.storymile.episode.details.impl.generated.resources.Res
import software.ralf.storymile.episode.details.impl.generated.resources.episode_add_to_queue
import software.ralf.storymile.episode.details.impl.generated.resources.episode_author
import software.ralf.storymile.episode.details.impl.generated.resources.episode_cancel_action
import software.ralf.storymile.episode.details.impl.generated.resources.episode_cancel_offline_action
import software.ralf.storymile.episode.details.impl.generated.resources.episode_cancel_storage_action
import software.ralf.storymile.episode.details.impl.generated.resources.episode_cancel_wifi_action
import software.ralf.storymile.episode.details.impl.generated.resources.episode_download
import software.ralf.storymile.episode.details.impl.generated.resources.episode_download_cancel
import software.ralf.storymile.episode.details.impl.generated.resources.episode_download_offline
import software.ralf.storymile.episode.details.impl.generated.resources.episode_download_retry
import software.ralf.storymile.episode.details.impl.generated.resources.episode_download_retry_now
import software.ralf.storymile.episode.details.impl.generated.resources.episode_download_retrying
import software.ralf.storymile.episode.details.impl.generated.resources.episode_download_storage
import software.ralf.storymile.episode.details.impl.generated.resources.episode_download_wifi
import software.ralf.storymile.episode.details.impl.generated.resources.episode_downloaded
import software.ralf.storymile.episode.details.impl.generated.resources.episode_in_queue
import software.ralf.storymile.episode.details.impl.generated.resources.episode_more
import software.ralf.storymile.episode.details.impl.generated.resources.episode_no_description
import software.ralf.storymile.episode.details.impl.generated.resources.episode_open_show
import software.ralf.storymile.episode.details.impl.generated.resources.episode_play_now
import software.ralf.storymile.episode.details.impl.generated.resources.episode_published
import software.ralf.storymile.episode.details.impl.generated.resources.episode_remove_from_queue
import software.ralf.storymile.episode.details.impl.generated.resources.episode_remove_from_saved
import software.ralf.storymile.episode.details.impl.generated.resources.episode_retry_action
import software.ralf.storymile.episode.details.impl.generated.resources.episode_retry_now_action
import software.ralf.storymile.episode.details.impl.generated.resources.episode_save
import software.ralf.storymile.episode.details.impl.generated.resources.episode_saved
import software.ralf.storymile.episode.details.impl.generated.resources.episode_show_notes
import software.ralf.storymile.templates.LocalAnimatedVisibilityScope
import software.ralf.storymile.theme.AppTheme

@ContributesRenderer
class EpisodeDetailsRenderer : ComposeRenderer<EpisodeDetailsPresenterImpl.Model>() {
  @Composable
  override fun Compose(model: EpisodeDetailsPresenterImpl.Model, modifier: Modifier) {
    Column(
      modifier
        .fillMaxSize()
        .then(if (LocalEpisodeDetailsPane.current) Modifier else Modifier.screenTransition())
        .testTag("episode-details-screen"),
    ) {
      val scrollState = key(model.details.episodeKey) { rememberScrollState() }
      if (!LocalEpisodeDetailsPane.current) {
        EpisodeDetailsTitleBar(onBack = model.onBack, onOpenSettings = model.onOpenSettings)
      }
      BoxWithConstraints(
        modifier = Modifier.weight(1f).fillMaxWidth(),
        contentAlignment = Alignment.TopCenter,
      ) {
        val padding = if (maxWidth < 600.dp) 16.dp else 32.dp
        val spacing = 20.dp
        val availableHeight = maxHeight - padding * 2
        Column(
          modifier =
            Modifier.widthIn(max = 800.dp)
              .fillMaxWidth()
              .verticalScroll(scrollState)
              .testTag("episode-details-content")
              .padding(padding),
          verticalArrangement = Arrangement.spacedBy(spacing),
        ) {
          EpisodeHeader(
            model = model,
            availableHeight = availableHeight,
            spacing = spacing,
          )
          HorizontalDivider(color = AppTheme.colorScheme.outlineVariant)
          Text(
            text = stringResource(Res.string.episode_show_notes),
            modifier = Modifier.semantics { heading() },
            style = AppTheme.typography.titleMedium,
          )
          Text(
            text =
              model.details.episode.descriptionText().ifBlank {
                stringResource(Res.string.episode_no_description)
              },
            modifier =
              Modifier.episodeSharedElement(
                  episodeKey = model.details.episodeKey,
                  element = EpisodeSharedElement.Description,
                  fromPreviousEntry = true,
                )
                .testTag("episode-details-description"),
            style = AppTheme.typography.bodyLarge.copy(textMotion = TextMotion.Animated),
          )
        }
      }
    }
  }

  /** Fits the cover above both action rows. Short viewports can still scroll the whole header. */
  @Composable
  private fun EpisodeHeader(
    model: EpisodeDetailsPresenterImpl.Model,
    availableHeight: Dp,
    spacing: Dp,
  ) {
    val maxArtworkSize = 280.dp
    Layout(
      modifier = Modifier.fillMaxWidth(),
      content = {
        PodcastArtwork(
          artworkUrl = model.details.artworkUrl,
          // Keep the cover sharp when the mini player disappears or the window grows.
          requestSize = maxArtworkSize,
          modifier =
            Modifier.episodeSharedElement(
                episodeKey = model.details.episodeKey,
                element = EpisodeSharedElement.Artwork,
                fromPreviousEntry = true,
              )
              .testTag("episode-details-artwork"),
        )
        Column(verticalArrangement = Arrangement.spacedBy(spacing)) {
          Metadata(model)
          Actions(model)
        }
      },
    ) { (artwork, details), constraints ->
      // Measure wrapped titles and action labels before assigning the remaining space to the cover.
      val body = details.measure(constraints)
      val gap = spacing.roundToPx()
      val remaining = availableHeight.roundToPx() - body.height - gap
      val size =
        remaining
          .coerceIn(minimumValue = 160.dp.roundToPx(), maximumValue = maxArtworkSize.roundToPx())
          .coerceAtMost(constraints.maxWidth)
      val cover = artwork.measure(Constraints.fixed(width = size, height = size))
      layout(width = body.width, height = cover.height + gap + body.height) {
        cover.placeRelative(x = (body.width - cover.width) / 2, y = 0)
        body.placeRelative(x = 0, y = cover.height + gap)
      }
    }
  }

  @Composable
  private fun Actions(model: EpisodeDetailsPresenterImpl.Model) {
    Column(
      modifier = Modifier.testTag("episode-details-actions"),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      BoxWithConstraints(Modifier.fillMaxWidth()) {
        val buttonsPerRow = if (maxWidth < 320.dp * LocalDensity.current.fontScale) 1 else 2
        FlowRow(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
          maxItemsInEachRow = buttonsPerRow,
        ) {
          OutlinedButton(
            onClick = model.onPlayNow,
            modifier =
              Modifier.weight(1f)
                .episodeSharedElement(
                  episodeKey = model.details.episodeKey,
                  element = EpisodeSharedElement.Play,
                  fromPreviousEntry = true,
                )
                .testTag("episode-details-play"),
            border = BorderStroke(1.dp, AppTheme.colorScheme.primary),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
          ) {
            Icon(
              imageVector = Icons.Filled.PlayArrow,
              contentDescription = null,
              modifier = Modifier.size(ButtonDefaults.IconSize),
            )
            Spacer(Modifier.size(ButtonDefaults.IconSpacing))
            Text(stringResource(Res.string.episode_play_now), textAlign = TextAlign.Center)
          }
          val removeFromQueueLabel = stringResource(Res.string.episode_remove_from_queue)
          Button(
            onClick = model.onToggleQueue,
            enabled = model.queueEnabled,
            modifier =
              Modifier.weight(1f).testTag("episode-details-add-to-queue").semantics {
                if (model.isQueued) {
                  onClick(label = removeFromQueueLabel, action = null)
                }
              },
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
          ) {
            key(model.details.episodeKey) {
              QueueIcon(
                isQueued = model.isQueued,
                modifier = Modifier.size(ButtonDefaults.IconSize),
              )
              Spacer(Modifier.size(ButtonDefaults.IconSpacing))
              AnimatedContent(targetState = model.isQueued, label = "Queue label") { isQueued ->
                val label =
                  if (isQueued) Res.string.episode_in_queue else Res.string.episode_add_to_queue
                Text(
                  text = stringResource(label),
                  modifier =
                    if (isQueued == model.isQueued) Modifier else Modifier.clearAndSetSemantics {},
                  textAlign = TextAlign.Center,
                )
              }
            }
          }
        }
      }
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        val saveLabel =
          stringResource(if (model.isSaved) Res.string.episode_saved else Res.string.episode_save)
        SecondaryAction(
          label = { ActionLabel(saveLabel) },
          icon = {
            CrossfadeIcon(
              imageVector =
                if (model.isSaved) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
              modifier = it,
            )
          },
          tag = "episode-details-save",
          onClick = model.onToggleSave,
          modifier = Modifier.weight(1f),
          enabled = model.saveEnabled,
          contentDescription =
            if (model.isSaved) stringResource(Res.string.episode_remove_from_saved) else saveLabel,
        )
        model.download?.let { action ->
          key(model.details.episodeKey) {
            DownloadAction(action = action, modifier = Modifier.weight(1f))
          }
        }
        val moreLabel = stringResource(Res.string.episode_more)
        SecondaryAction(
          label = { ActionLabel(moreLabel) },
          icon = { CrossfadeIcon(imageVector = Icons.Filled.MoreVert, modifier = it) },
          contentDescription = moreLabel,
          tag = "episode-details-more",
          onClick = model.onMore,
          modifier = Modifier.weight(1f),
        )
      }
    }
  }

  /** The label shows progress. The accessibility description names the available action. */
  @Composable
  private fun DownloadAction(action: EpisodeDownloadAction, modifier: Modifier) {
    val status = action.status
    val completed = status is Status.Complete
    val container = AppTheme.colorScheme.primaryContainer
    val tint by
      animateColorAsState(
        targetValue = if (completed) container else container.copy(alpha = 0f),
        animationSpec = tween(durationMillis = if (completed) 300 else 340),
        label = "Downloaded background",
      )
    SecondaryAction(
      label = { DownloadLabel(action) },
      icon = { DownloadIcon(status = status, modifier = it) },
      colors =
        IconButtonDefaults.outlinedIconButtonColors(
          containerColor = tint,
          contentColor = AppTheme.colorScheme.primary,
          disabledContainerColor = tint,
          disabledContentColor = if (completed) AppTheme.colorScheme.primary else Color.Unspecified,
        ),
      tag = "episode-details-download",
      enabled = action.onClick != null,
      onClick = { action.onClick?.invoke() },
      modifier = modifier,
      contentDescription =
        when (status) {
          Status.WaitingForWifi -> stringResource(Res.string.episode_cancel_wifi_action)
          Status.WaitingForNetwork -> stringResource(Res.string.episode_cancel_offline_action)
          Status.WaitingForStorage -> stringResource(Res.string.episode_cancel_storage_action)
          is Status.Retrying ->
            if (status.canRetryNow) {
              stringResource(Res.string.episode_retry_now_action)
            } else {
              stringResource(Res.string.episode_download_retrying)
            }
          Status.Pending,
          is Status.Downloading -> stringResource(Res.string.episode_cancel_action)
          is Status.Failed -> stringResource(Res.string.episode_retry_action)
          else -> downloadLabel(action)
        },
    )
  }

  @Composable
  private fun DownloadLabel(action: EpisodeDownloadAction) {
    AnimatedContent(
      targetState = action,
      // Update percentages in place, even if the transfer starts during the label transition.
      contentKey = { if (it.status is Status.Downloading) Status.Pending else it.status },
      contentAlignment = Alignment.Center,
      transitionSpec = {
        val enter =
          fadeIn(tween(durationMillis = 120, delayMillis = 150)) +
            slideInVertically(tween(durationMillis = 120, delayMillis = 150)) { it / 6 }
        val exit =
          fadeOut(tween(durationMillis = 120, delayMillis = 30)) +
            slideOutVertically(tween(durationMillis = 120, delayMillis = 30)) { -it / 6 }
        (enter togetherWith exit).using(null)
      },
      label = "Download label",
    ) {
      ActionLabel(downloadLabel(it))
    }
  }

  @Composable
  private fun downloadLabel(action: EpisodeDownloadAction): String {
    val status = action.status
    return when (status) {
      null -> stringResource(Res.string.episode_download)
      Status.WaitingForWifi -> stringResource(Res.string.episode_download_wifi)
      Status.WaitingForNetwork -> stringResource(Res.string.episode_download_offline)
      Status.WaitingForStorage -> stringResource(Res.string.episode_download_storage)
      is Status.Retrying ->
        stringResource(
          if (status.canRetryNow) Res.string.episode_download_retry_now
          else Res.string.episode_download_retrying,
        )
      Status.Pending -> stringResource(Res.string.episode_download_cancel)
      is Status.Downloading -> {
        val total = status.total
        if (total != null && total > 0) {
          val percent = (100.0 * status.bytes / total).toInt().coerceIn(0, 100)
          "$percent%"
        } else {
          stringResource(Res.string.episode_download_cancel)
        }
      }
      is Status.Failed -> stringResource(Res.string.episode_download_retry)
      is Status.Complete -> stringResource(Res.string.episode_downloaded)
    }
  }

  @Composable
  private fun SecondaryAction(
    label: @Composable () -> Unit,
    icon: @Composable (Modifier) -> Unit,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean = true,
    contentDescription: String,
    colors: IconButtonColors =
      IconButtonDefaults.outlinedIconButtonColors(contentColor = AppTheme.colorScheme.primary),
  ) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
      OutlinedIconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.testTag(tag).semantics { this.contentDescription = contentDescription },
        border = BorderStroke(1.dp, AppTheme.colorScheme.outlineVariant),
        colors = colors,
      ) {
        icon(Modifier.size(24.dp))
      }
      label()
    }
  }

  @Composable
  private fun ActionLabel(label: String) {
    Text(
      text = label,
      modifier = Modifier.clearAndSetSemantics {},
      style = AppTheme.typography.labelMedium,
      color = AppTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
    )
  }

  @Composable
  private fun Metadata(model: EpisodeDetailsPresenterImpl.Model) {
    val details = model.details
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(
        text = details.episode.title,
        modifier =
          Modifier.episodeSharedElement(
              episodeKey = model.details.episodeKey,
              element = EpisodeSharedElement.Title,
              fromPreviousEntry = true,
            )
            .testTag("episode-details-title")
            .semantics { heading() },
        style = AppTheme.typography.headlineSmall.copy(textMotion = TextMotion.Animated),
      )
      Text(
        text = details.podcastTitle,
        modifier =
          Modifier.episodeSharedElement(
              episodeKey = model.details.episodeKey,
              element = EpisodeSharedElement.Subtitle,
              fromPreviousEntry = true,
            )
            .testTag("episode-details-subtitle")
            .then(
              if (model.onOpenShow == null) {
                Modifier
              } else {
                Modifier.clickable(
                  onClickLabel = stringResource(Res.string.episode_open_show),
                  role = Role.Button,
                  onClick = model.onOpenShow,
                )
              },
            ),
        style = AppTheme.typography.titleMedium.copy(textMotion = TextMotion.Animated),
      )
      details.episode.durationText()?.let { duration ->
        Text(
          text = duration,
          modifier =
            Modifier.episodeSharedElement(
                episodeKey = model.details.episodeKey,
                element = EpisodeSharedElement.Duration,
                fromPreviousEntry = true,
              )
              .testTag("episode-details-duration"),
          style = AppTheme.typography.bodyMedium.copy(textMotion = TextMotion.Animated),
          color = AppTheme.colorScheme.onSurfaceVariant,
        )
      }
      details.episode.author
        ?.takeIf { it.isNotBlank() }
        ?.let { author ->
          Text(
            text = stringResource(Res.string.episode_author, author),
            style = AppTheme.typography.bodyMedium,
            color = AppTheme.colorScheme.onSurfaceVariant,
          )
        }
      val publishedAt = details.episode.publishedAt
      remember(publishedAt) { publicationDateText(publishedAt) }
        ?.let { date ->
          Text(
            text = stringResource(Res.string.episode_published, date),
            style = AppTheme.typography.bodySmall,
            color = AppTheme.colorScheme.onSurfaceVariant,
          )
        }
    }
  }

  @Composable
  private fun Modifier.screenTransition(): Modifier {
    val visibilityScope = LocalAnimatedVisibilityScope.current
    val transition =
      if (visibilityScope == null) {
        this
      } else {
        with(visibilityScope) {
          animateEnterExit(
            enter = fadeIn(tween(durationMillis = 100, delayMillis = 350)),
            exit = fadeOut(tween(100)),
          )
        }
      }
    return transition.background(AppTheme.colorScheme.background)
  }
}
