package software.ralf.storymile.playback

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.vectorResource
import software.ralf.storymile.playback.PlaybackPresenterImpl.PlayerModel
import software.ralf.storymile.playback.impl.generated.resources.Res
import software.ralf.storymile.playback.impl.generated.resources.chapter_count
import software.ralf.storymile.playback.impl.generated.resources.chapter_next
import software.ralf.storymile.playback.impl.generated.resources.chapter_number
import software.ralf.storymile.playback.impl.generated.resources.chapter_previous
import software.ralf.storymile.playback.impl.generated.resources.chapter_title
import software.ralf.storymile.playback.impl.generated.resources.chapters
import software.ralf.storymile.playback.impl.generated.resources.chapters_off
import software.ralf.storymile.playback.impl.generated.resources.close
import software.ralf.storymile.playback.impl.generated.resources.episode_info
import software.ralf.storymile.playback.impl.generated.resources.no_chapters
import software.ralf.storymile.playback.impl.generated.resources.playback_speed
import software.ralf.storymile.playback.impl.generated.resources.queue
import software.ralf.storymile.playback.impl.generated.resources.sleep
import software.ralf.storymile.playback.impl.generated.resources.sleep_minutes
import software.ralf.storymile.playback.impl.generated.resources.sleep_off
import software.ralf.storymile.playback.impl.generated.resources.sleep_timer
import software.ralf.storymile.playback.impl.generated.resources.speed
import software.ralf.storymile.screen.LocalScreenSize
import software.ralf.storymile.templates.LocalPlaybackTransition
import software.ralf.storymile.theme.AppTheme

internal object PlaybackOptions {
  private val tooltipInset = 24.dp
  private val tooltipMaxWidth = 320.dp

  @Composable
  fun Actions(
    player: PlayerModel,
    onSelect: (Panel) -> Unit,
    listButtons: Map<Panel, FocusRequester>,
  ) {
    val hint = if (player.chapters.isEmpty()) stringResource(Res.string.no_chapters) else null
    val gap = if (hint == null) 0.dp else tooltipSpace(hint)
    Row(Modifier.fillMaxWidth().padding(top = gap)) {
      PlaybackSpeedControls.Button(
        player = player,
        onClick = { onSelect(Panel.SPEED) },
        modifier = Modifier.weight(1f),
      )
      ActionButton(
        label =
          if (player.sleepMinutes != null) {
            stringResource(Res.string.sleep_minutes, player.sleepMinutes)
          } else {
            stringResource(Res.string.sleep)
          },
        icon = Icons.Default.DarkMode,
        modifier = Modifier.weight(1f).testTag("playback-sleep"),
        enabled = player.onSleep != null,
        onClick = { onSelect(Panel.SLEEP) },
      )
      ActionButton(
        label = stringResource(Res.string.queue),
        icon = Icons.AutoMirrored.Filled.List,
        modifier =
          Modifier.weight(1f)
            .focusRequester(listButtons.getValue(Panel.QUEUE))
            .testTag("playback-queue"),
        onClick = { onSelect(Panel.QUEUE) },
      )
      val chapters =
        Modifier.focusRequester(listButtons.getValue(Panel.CHAPTERS)).testTag("playback-chapters")
      if (hint != null) {
        Box(Modifier.weight(1f)) {
          key(player.currentEpisode.episodeKey) {
            EmptyChaptersButton(message = hint, modifier = chapters)
          }
        }
      } else {
        ActionButton(
          label = stringResource(Res.string.chapters),
          icon = Icons.AutoMirrored.Outlined.MenuBook,
          modifier = Modifier.weight(1f).then(chapters),
          onClick = { onSelect(Panel.CHAPTERS) },
        )
      }
    }
  }

  /** Keep Play clear even when the message wraps. Reserve the space before the first tap. */
  @Composable
  private fun tooltipSpace(message: String): Dp {
    val width = minOf(tooltipMaxWidth, LocalScreenSize.current.width - tooltipInset * 2)
    val measurer = rememberTextMeasurer()
    val style = AppTheme.typography.bodyMedium
    return with(LocalDensity.current) {
      // Allow for the tooltip padding, info icon and gap before the text.
      val textWidth = (width - 52.dp).roundToPx().coerceAtLeast(1)
      val layout =
        measurer.measure(
          text = message,
          style = style,
          constraints = Constraints(maxWidth = textWidth),
        )
      layout.size.height.toDp().coerceAtLeast(20.dp) + 12.dp
    }
  }

  /** Explain why there is no list without opening a panel or taking focus from playback. */
  @Composable
  private fun EmptyChaptersButton(message: String, modifier: Modifier) {
    val state = rememberTooltipState()
    val scope = rememberCoroutineScope()
    TooltipBox(
      positionProvider =
        TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
      state = state,
      focusable = false,
      enableUserInput = false,
      tooltip = {
        Box(Modifier.padding(horizontal = tooltipInset)) {
          PlainTooltip(
            caretShape = TooltipDefaults.caretShape(),
            shape = AppTheme.shapes.medium,
            maxWidth = tooltipMaxWidth,
            containerColor = AppTheme.colorScheme.primaryFixed,
            contentColor = AppTheme.colorScheme.onPrimaryFixed,
          ) {
            Row(
              modifier = Modifier.padding(4.dp),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(
                imageVector = Icons.Outlined.Info,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
              )
              Text(text = message, style = AppTheme.typography.bodyMedium)
            }
          }
        }
      },
    ) {
      ActionButton(
        label = stringResource(Res.string.chapters),
        icon = vectorResource(Res.drawable.chapters_off),
        modifier = modifier.fillMaxWidth().semantics { stateDescription = message },
        onClick = { scope.launch { state.show() } },
      )
    }
  }

  @Composable
  private fun ActionButton(
    label: String,
    icon: ImageVector,
    modifier: Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
  ) {
    TextButton(
      onClick = onClick,
      enabled = enabled,
      contentPadding = PaddingValues(horizontal = 0.dp, vertical = 8.dp),
      modifier = modifier,
    ) {
      // Keep short labels at their natural width while the list pane resizes the player.
      Column(
        modifier = Modifier.width(IntrinsicSize.Max),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(32.dp))
        Text(
          text = label,
          style = AppTheme.typography.bodyMedium,
          color = AppTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }

  /** The arrows seek to adjacent chapters. The center of the row opens the chapter list. */
  @Composable
  fun Chapter(
    player: PlayerModel,
    index: Int,
    focusRequester: FocusRequester,
    onClick: () -> Unit,
  ) {
    val previous = player.chapters.getOrNull(index - 1)
    val next = player.chapters.getOrNull(index + 1)
    val number = index + 1
    val count = player.chapters.size
    val spokenCount = stringResource(Res.string.chapter_number, number, count)
    val color = AppTheme.colorScheme.primary
    val colors = IconButtonDefaults.iconButtonColors(contentColor = color)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      IconButton(
        onClick = { previous?.let(player.onChapter) },
        modifier = Modifier.testTag("playback-previous-chapter"),
        enabled = previous != null,
        colors = colors,
      ) {
        Icon(
          imageVector = Icons.AutoMirrored.Filled.NavigateBefore,
          contentDescription = stringResource(Res.string.chapter_previous),
        )
      }
      Row(
        modifier =
          Modifier.weight(1f)
            .testTag("playback-current-chapter")
            .focusRequester(focusRequester)
            .clip(AppTheme.shapes.small)
            .clickable(
              role = Role.Button,
              onClickLabel = stringResource(Res.string.chapters),
              onClick = onClick,
            )
            .heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Icon(Icons.Default.GraphicEq, null, Modifier.size(24.dp), tint = color)
        Text(
          text = stringResource(Res.string.chapter_count, number, count),
          modifier =
            Modifier.width(IntrinsicSize.Max).clearAndSetSemantics {
              contentDescription = spokenCount
            },
          style = AppTheme.typography.labelLarge,
          color = color,
          maxLines = 1,
        )
        Text(
          text = player.chapters[index].title ?: stringResource(Res.string.chapter_title, number),
          modifier = Modifier.width(IntrinsicSize.Max),
          style = AppTheme.typography.titleMedium,
          color = color,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      IconButton(
        onClick = { next?.let(player.onChapter) },
        modifier = Modifier.testTag("playback-next-chapter"),
        enabled = next != null,
        colors = colors,
      ) {
        Icon(
          imageVector = Icons.AutoMirrored.Filled.NavigateNext,
          contentDescription = stringResource(Res.string.chapter_next),
        )
      }
    }
  }

  @Composable
  fun Dialog(panel: Panel?, player: PlayerModel, expanded: Boolean, onDismiss: () -> Unit) {
    val transition = LocalPlaybackTransition.current
    val visible by
      remember(transition, expanded) {
        derivedStateOf {
          transition == null || if (expanded) transition.fraction > 0f else transition.fraction < 1f
        }
      }
    LaunchedEffect(visible) {
      if (!visible) {
        onDismiss()
      }
    }
    if (panel == null || panel.isList || !visible) {
      return
    }
    if (panel == Panel.SPEED) {
      PlaybackSpeedControls.Sheet(player = player, onDismiss = onDismiss)
      return
    }
    BasicAlertDialog(onDismissRequest = onDismiss) {
      Surface(
        shape = AlertDialogDefaults.shape,
        color = AlertDialogDefaults.containerColor,
        tonalElevation = AlertDialogDefaults.TonalElevation,
      ) {
        Column(Modifier.padding(24.dp)) {
          Text(
            text = stringResource(panel.title),
            modifier = Modifier.padding(bottom = 16.dp),
            color = AlertDialogDefaults.titleContentColor,
            style = AppTheme.typography.headlineSmall,
          )
          CompositionLocalProvider(
            LocalContentColor provides AlertDialogDefaults.textContentColor,
          ) {
            ProvideTextStyle(AppTheme.typography.bodyMedium) {
              LazyColumn(
                modifier =
                  Modifier.weight(1f, fill = false)
                    .padding(bottom = 24.dp)
                    .heightIn(max = 420.dp)
                    .testTag("playback-options"),
              ) {
                options(panel = panel, player = player, onDismiss = onDismiss)
              }
            }
          }
          TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
            Text(stringResource(Res.string.close))
          }
        }
      }
    }
  }

  private fun LazyListScope.options(panel: Panel, player: PlayerModel, onDismiss: () -> Unit) {
    when (panel) {
      Panel.SPEED,
      Panel.CHAPTERS,
      Panel.QUEUE -> Unit // Each has its own surface.
      Panel.SLEEP ->
        items(listOf(null, 15, 30, 45, 60)) { minutes ->
          Choice(
            if (minutes == null) stringResource(Res.string.sleep_off)
            else stringResource(Res.string.sleep_minutes, minutes),
            "sleep-${minutes ?: "off"}",
            selected = player.sleepMinutes == minutes,
          ) {
            player.onSleep?.invoke(minutes)
            onDismiss()
          }
        }
      Panel.INFO ->
        item {
          Column {
            Text(player.title, style = AppTheme.typography.titleMedium)
            Text(player.showTitle, modifier = Modifier.padding(vertical = 8.dp))
            player.description?.let { Text(it) }
          }
        }
    }
  }

  @Composable
  private fun Choice(
    title: String,
    tag: String,
    selected: Boolean,
    onClick: () -> Unit,
  ) {
    ListItem(
      modifier =
        Modifier.fillMaxWidth().testTag("playback-option-$tag").clickable(onClick = onClick),
      trailingContent = { RadioButton(selected = selected, onClick = null) },
      colors = ListItemDefaults.colors(containerColor = AppTheme.colorScheme.surfaceContainerHigh),
    ) {
      Text(title)
    }
  }

  enum class Panel {
    SPEED,
    SLEEP,
    QUEUE,
    CHAPTERS,
    INFO;

    /** Lists share an adaptive pane on large screens and a bottom sheet on phones. */
    val isList: Boolean
      get() = this == QUEUE || this == CHAPTERS

    val label
      get() =
        when (this) {
          SPEED -> Res.string.speed
          SLEEP -> Res.string.sleep
          QUEUE -> Res.string.queue
          CHAPTERS -> Res.string.chapters
          INFO -> Res.string.episode_info
        }

    val title
      get() =
        when (this) {
          SPEED -> Res.string.playback_speed
          SLEEP -> Res.string.sleep_timer
          else -> label
        }
  }
}
