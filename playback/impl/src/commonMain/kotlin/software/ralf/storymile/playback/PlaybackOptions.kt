package software.ralf.storymile.playback

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import software.ralf.storymile.playback.PlaybackPresenterImpl.PlayerModel
import software.ralf.storymile.playback.impl.generated.resources.Res
import software.ralf.storymile.playback.impl.generated.resources.chapter_count
import software.ralf.storymile.playback.impl.generated.resources.chapter_next
import software.ralf.storymile.playback.impl.generated.resources.chapter_number
import software.ralf.storymile.playback.impl.generated.resources.chapter_previous
import software.ralf.storymile.playback.impl.generated.resources.chapter_title
import software.ralf.storymile.playback.impl.generated.resources.chapters
import software.ralf.storymile.playback.impl.generated.resources.close
import software.ralf.storymile.playback.impl.generated.resources.episode_info
import software.ralf.storymile.playback.impl.generated.resources.playback_speed
import software.ralf.storymile.playback.impl.generated.resources.queue
import software.ralf.storymile.playback.impl.generated.resources.sleep
import software.ralf.storymile.playback.impl.generated.resources.sleep_minutes
import software.ralf.storymile.playback.impl.generated.resources.sleep_off
import software.ralf.storymile.playback.impl.generated.resources.sleep_timer
import software.ralf.storymile.playback.impl.generated.resources.speed
import software.ralf.storymile.templates.LocalPlaybackTransition
import software.ralf.storymile.theme.AppTheme

internal object PlaybackOptions {
  @Composable
  fun Actions(
    player: PlayerModel,
    onSelect: (Panel) -> Unit,
    listButtons: Map<Panel, FocusRequester>,
  ) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
      PlaybackSpeedControls.Button(
        player,
        onClick = { onSelect(Panel.SPEED) },
        modifier = Modifier.weight(1f),
      )
      listOf(Panel.SLEEP, Panel.QUEUE, Panel.CHAPTERS).forEach { panel ->
        TextButton(
          onClick = { onSelect(panel) },
          enabled =
            when (panel) {
              Panel.SLEEP -> player.onSleep != null
              Panel.CHAPTERS -> player.chapters.isNotEmpty()
              else -> true
            },
          contentPadding = PaddingValues(horizontal = 0.dp, vertical = 8.dp),
          modifier =
            Modifier.weight(1f)
              .then(listButtons[panel]?.let { Modifier.focusRequester(it) } ?: Modifier)
              .testTag("playback-${panel.name.lowercase()}"),
        ) {
          Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            when (panel) {
              Panel.SLEEP -> Icon(Icons.Default.DarkMode, null, Modifier.size(32.dp))
              Panel.QUEUE -> Icon(Icons.AutoMirrored.Filled.List, null, Modifier.size(32.dp))
              Panel.CHAPTERS ->
                Icon(Icons.AutoMirrored.Outlined.MenuBook, null, Modifier.size(32.dp))
              Panel.SPEED,
              Panel.INFO -> Unit
            }
            Text(
              if (panel == Panel.SLEEP && player.sleepMinutes != null)
                stringResource(Res.string.sleep_minutes, player.sleepMinutes)
              else stringResource(panel.label),
              style = AppTheme.typography.bodyMedium,
              color = AppTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }
  }

  /** The arrows seek to adjacent chapters. The center of the row opens the chapter list. */
  @Composable
  fun Chapter(player: PlayerModel, focusRequester: FocusRequester, onClick: () -> Unit) {
    val index = player.activeChapterIndex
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
          modifier = Modifier.clearAndSetSemantics { contentDescription = spokenCount },
          style = AppTheme.typography.labelLarge,
          color = color,
          maxLines = 1,
        )
        Text(
          text = player.chapters[index].title ?: stringResource(Res.string.chapter_title, number),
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
