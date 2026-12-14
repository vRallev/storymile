package software.ralf.storymile.playback

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.lerp
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.stringResource
import software.ralf.app.platform.inject.ContributesRenderer
import software.ralf.app.platform.presenter.compose.backgesture.LocalBackGestureDispatcherPresenter
import software.ralf.app.platform.renderer.ComposeRenderer
import software.ralf.storymile.design.PaneDivider
import software.ralf.storymile.design.ProfileButton
import software.ralf.storymile.playback.PlaybackOptions.Panel
import software.ralf.storymile.playback.impl.generated.resources.Res
import software.ralf.storymile.playback.impl.generated.resources.collapse_player
import software.ralf.storymile.playback.impl.generated.resources.more_options
import software.ralf.storymile.playback.impl.generated.resources.now_playing
import software.ralf.storymile.playback.impl.generated.resources.playback_failed
import software.ralf.storymile.playback.impl.generated.resources.playback_speed
import software.ralf.storymile.player.PlaybackSpeed
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.screen.LocalScreenSize
import software.ralf.storymile.screen.ScreenSize
import software.ralf.storymile.templates.LocalCollapsePlayback
import software.ralf.storymile.templates.LocalPlaybackTransition
import software.ralf.storymile.theme.AppTheme

@ContributesRenderer
class PlaybackScreenRenderer : ComposeRenderer<PlaybackPresenterImpl.ScreenModel>() {
  @Composable
  override fun Compose(model: PlaybackPresenterImpl.ScreenModel, modifier: Modifier) {
    var panel by remember { mutableStateOf<Panel?>(null) }
    val player = model.player
    // Keep the outgoing list mounted while the pane slides away.
    var lastList by remember { mutableStateOf(Panel.QUEUE) }
    var openedFor by remember { mutableStateOf(player.currentEpisode.episodeKey) }
    val available = lastList != Panel.CHAPTERS || player.hasChaptersFor(openedFor)
    val listOpen = panel?.isList == true && available
    // Remove an obsolete list immediately so auto-advance cannot expose the next episode's
    // chapters to a tap while this pane animates out.
    val paneProgress = remember(available) { Animatable(0f) }
    val queueState = rememberLazyListState()
    val chapterState = rememberLazyListState()
    val lists =
      remember(queueState, chapterState) {
        mapOf(Panel.QUEUE to queueState, Panel.CHAPTERS to chapterState)
      }
    val listButtons = remember { ListButtons() }
    val close = { panel = null }
    val closeList = {
      close()
      listButtons.restorePending = true
    }
    LaunchedEffect(available) {
      if (!available && panel == Panel.CHAPTERS) {
        close()
      }
    }
    val listState = lists.getValue(lastList)
    BoxWithConstraints(modifier.fillMaxSize()) {
      val pane =
        paneWidth(maxWidth = maxWidth, panel = lastList, open = listOpen, progress = paneProgress)
      if (pane == null) {
        listButtons.RestoreFocus(player)
      }
      Row(
        Modifier.fillMaxSize()
          .dismissOnEscape(enabled = listOpen && pane != null, onClose = closeList),
      ) {
        Player(
          model = model,
          modifier = Modifier.weight(1f),
          paneProgress = { paneProgress.value },
          listButtons = listButtons,
          chaptersBesidePlayer = pane != null && lastList == Panel.CHAPTERS,
          onPanel = { selection ->
            listButtons.restorePending = false
            if (selection.isList && selection != panel) {
              lastList = selection
              openedFor = player.currentEpisode.episodeKey
              lists.getValue(selection).showSelection(player = player, panel = selection)
            }
            panel = if (selection == panel) null else selection
          },
        )
        if (pane != null) {
          ListPane(
            player = player,
            panel = lastList,
            pane = pane,
            open = listOpen,
            listState = listState,
            onClose = closeList,
            modifier = Modifier.paneMotion { paneProgress.value },
          )
        }
      }
      if (listOpen && pane == null) {
        ListSheet(
          panel = lastList,
          player = player,
          listState = listState,
          onClose = closeList,
        )
      }
    }
    PlaybackOptions.Dialog(panel = panel, player = player, expanded = true, onDismiss = close)
  }

  /** Let Escape close the side pane before the player. Modal sheets handle Escape internally. */
  private fun Modifier.dismissOnEscape(enabled: Boolean, onClose: () -> Unit): Modifier =
    onKeyEvent {
      if (enabled && it.key == Key.Escape && it.type == KeyEventType.KeyDown) {
        onClose()
        true
      } else {
        false
      }
    }

  /** A chapter list only applies to the episode for which it was opened. */
  private fun PlaybackPresenterImpl.PlayerModel.hasChaptersFor(key: EpisodeKey): Boolean =
    currentEpisode.episodeKey == key && chapters.isNotEmpty()

  /**
   * Start one row before the selection. Keep the viewport when the layout or queue order changes.
   */
  private fun LazyListState.showSelection(player: PlaybackPresenterImpl.PlayerModel, panel: Panel) {
    val currentIndex =
      if (panel == Panel.CHAPTERS) {
        player.activeChapterIndex
      } else {
        player.queuedEpisodes.indexOfFirst { it.episodeKey == player.currentEpisode.episodeKey }
      }
    requestScrollToItem((currentIndex - 1).coerceAtLeast(0))
  }

  /** Narrow windows put the list in a modal sheet over the player. */
  @Composable
  private fun ListSheet(
    panel: Panel,
    player: PlaybackPresenterImpl.PlayerModel,
    listState: LazyListState,
    onClose: () -> Unit,
  ) {
    if (panel == Panel.CHAPTERS) {
      PlaybackModalBottomSheet(
        onDismissRequest = onClose,
        modifier = Modifier.testTag("playback-chapters-sheet"),
      ) {
        PlaybackChapters(
          player = player,
          listState = listState,
          onClose = onClose,
          onChapter = player.onChapter,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    } else {
      PlaybackQueueSheet(player = player, listState = listState, onClose = onClose)
    }
  }

  /** Keeps the list measured at its full width until the closing animation finishes. */
  @Composable
  private fun paneWidth(
    maxWidth: Dp,
    panel: Panel,
    open: Boolean,
    progress: Animatable<Float, AnimationVector1D>,
  ): PlaybackPaneWidth? {
    val visible by remember(progress) { derivedStateOf { progress.value > 0f } }
    val pane = if (open || visible) playbackPaneWidth(width = maxWidth, panel = panel) else null
    val playback = LocalPlaybackTransition.current
    val moving by
      remember(playback) {
        derivedStateOf { playback != null && playback.fraction > 0f && playback.fraction < 1f }
      }
    LaunchedEffect(open, pane != null, moving) {
      // Pause an interrupted reveal so only the sheet controls the pane during a drag.
      if (pane == null || playback?.fraction == 0f) {
        progress.snapTo(0f)
      } else if (!moving) {
        progress.animateTo(targetValue = if (open) 1f else 0f, animationSpec = tween(450))
      }
    }
    return pane
  }

  /** Ignore list actions once dismissal starts, even while the last rows are still visible. */
  @Composable
  private fun ListPane(
    panel: Panel,
    player: PlaybackPresenterImpl.PlayerModel,
    pane: PlaybackPaneWidth,
    open: Boolean,
    listState: LazyListState,
    onClose: () -> Unit,
    modifier: Modifier,
  ) {
    Row(modifier) {
      if (pane.hingeWidth > 0.dp) {
        Spacer(Modifier.width(pane.hingeWidth))
      } else {
        PaneDivider()
      }
      val listModifier =
        Modifier.width(pane.listWidth)
          .fillMaxHeight()
          .background(AppTheme.colorScheme.surfaceContainerLowest)
          .testTag("playback-${panel.name.lowercase()}-pane")
          .padding(top = 8.dp)
      val dismiss = {
        if (open) {
          onClose()
        }
      }
      if (panel == Panel.CHAPTERS) {
        PlaybackChapters(
          player = player,
          listState = listState,
          onChapter = if (open) player.onChapter else { _ -> },
          onClose = dismiss,
          modifier = listModifier,
        )
      } else {
        PlaybackQueue(
          episodes = player.queuedEpisodes,
          currentEpisode = player.currentEpisode,
          onEpisode = if (open) player.onEpisode else { _ -> },
          onReorder = if (open) player.onReorder else { _, _ -> },
          listState = listState,
          onClose = dismiss,
          showCloseButton = true,
          modifier = listModifier,
        )
      }
    }
    LocalBackGestureDispatcherPresenter.current?.PredictiveBackHandlerPresenter(
      enabled = open,
    ) { progress ->
      progress.collect {}
      onClose()
    }
  }

  /** Reveals the list from the trailing edge without rewrapping its rows. */
  @Composable
  private fun Modifier.paneMotion(progress: () -> Float): Modifier {
    val playback = LocalPlaybackTransition.current
    return clipToBounds().layout { measurable, constraints ->
      val content = measurable.measure(constraints)
      val width = (content.width * progress()).roundToInt()
      layout(width = width, height = content.height) {
        // Move only the list during collapse. Resizing the player would move the shared controls'
        // expanded endpoints while they travel to the mini-player.
        val expansion = playback?.fraction ?: 1f
        content.placeRelative(x = (width * (1f - expansion)).roundToInt(), y = 0)
      }
    }
  }

  /** Fits the same playback controls into the space left beside the list. */
  @Composable
  private fun Player(
    model: PlaybackPresenterImpl.ScreenModel,
    modifier: Modifier,
    paneProgress: () -> Float,
    listButtons: ListButtons,
    chaptersBesidePlayer: Boolean,
    onPanel: (Panel) -> Unit,
  ) {
    val screenSize = LocalScreenSize.current
    val controlsScroll = rememberScrollState()
    val transition = LocalPlaybackTransition.current
    val fade = with(transition) { if (this == null) Modifier else Modifier.fade(expanded = true) }
    BoxWithConstraints(modifier.fillMaxHeight()) {
      val tablet = maxWidth >= 600.dp
      Column(Modifier.fillMaxSize()) {
        PlayerHeader(
          tablet = tablet,
          showProfile = screenSize.category != ScreenSize.Category.PHONE,
          landscape = screenSize.width > screenSize.height,
          onMore = { onPanel(Panel.INFO) },
          onOpenSettings = model.onOpenSettings,
        )
        Spacer(Modifier.height(if (screenSize.height < 600.dp) 8.dp else 24.dp))
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
          val progress = paneProgress()
          val shortPane = progress > 0f && screenSize.height < 600.dp
          val landscape =
            (maxWidth >= 600.dp && maxWidth > screenSize.height) ||
              (shortPane && maxWidth >= 440.dp)
          val largeControls = tablet && maxWidth >= 1000.dp
          if (landscape) {
            val spacing =
              if (shortPane) lerp(start = 32.dp, stop = 12.dp, fraction = progress) else 32.dp
            val artworkSize =
              landscapeArtworkSize(
                width = maxWidth,
                height = maxHeight,
                spacing = spacing,
                chaptersBesidePlayer = chaptersBesidePlayer,
              )
            Row(
              Modifier.fillMaxSize().padding(horizontal = spacing),
              horizontalArrangement = Arrangement.spacedBy(spacing),
              verticalAlignment =
                if (chaptersBesidePlayer) Alignment.CenterVertically else Alignment.Top,
            ) {
              PlaybackArtwork(
                modifier = Modifier.size(artworkSize),
                artworkUrl = model.player.artworkUrl,
              )
              PlayerDetails(
                player = model.player,
                progress = model.progress,
                large = largeControls,
                modifier =
                  fade
                    .weight(1f)
                    .verticalScroll(controlsScroll)
                    .padding(top = 16.dp, bottom = 24.dp),
                listButtons = listButtons,
                chaptersBesidePlayer = chaptersBesidePlayer,
                onPanel = onPanel,
              )
            }
          } else {
            val paddedWidth = (maxWidth - 48.dp).coerceAtLeast(0.dp)
            val available =
              if (screenSize.width >= 600.dp) {
                lerp(start = maxWidth * 0.7f, stop = paddedWidth, fraction = progress)
              } else {
                paddedWidth
              }
            // Keep artwork visible even at large font scales. On short windows the controls
            // scroll within their own viewport, and any unused height goes back to the cover.
            val spacing = 20.dp
            val contentHeight = (maxHeight - spacing).coerceAtLeast(0.dp)
            val reservedArtwork = minOf(available, contentHeight * 0.4f)
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
              BoxWithConstraints(Modifier.weight(1f, fill = false)) {
                PlaybackArtwork(
                  modifier = Modifier.size(minOf(available, maxHeight)),
                  artworkUrl = model.player.artworkUrl,
                )
              }
              Spacer(Modifier.height(spacing))
              PlayerDetails(
                player = model.player,
                progress = model.progress,
                large = tablet && !chaptersBesidePlayer,
                modifier =
                  fade
                    .fillMaxWidth()
                    .heightIn(max = contentHeight - reservedArtwork)
                    .verticalScroll(controlsScroll)
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 24.dp),
                contentWidth = available,
                listButtons = listButtons,
                chaptersBesidePlayer = chaptersBesidePlayer,
                onPanel = onPanel,
              )
            }
          }
        }
      }
    }
  }

  /** The simpler chapter controls leave more width for artwork. Reserve space for transport. */
  private fun landscapeArtworkSize(
    width: Dp,
    height: Dp,
    spacing: Dp,
    chaptersBesidePlayer: Boolean,
  ): Dp {
    val fraction = if (chaptersBesidePlayer) 0.54f else 0.44f
    return minOf(
      (width - spacing * 2) * fraction,
      (height - 24.dp).coerceAtLeast(0.dp),
      (width - spacing * 3 - 220.dp).coerceAtLeast(0.dp),
    )
  }

  @Composable
  private fun PlayerDetails(
    player: PlaybackPresenterImpl.PlayerModel,
    progress: PlaybackPresenterImpl.SeekModel,
    large: Boolean,
    modifier: Modifier,
    listButtons: ListButtons,
    chaptersBesidePlayer: Boolean,
    contentWidth: Dp = Dp.Unspecified,
    onPanel: (Panel) -> Unit,
  ) {
    Box(modifier, contentAlignment = Alignment.TopCenter) {
      Column(
        modifier =
          if (contentWidth.isSpecified) Modifier.widthIn(max = contentWidth)
          else Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        Column {
          PlaybackControls.Details(
            player = player,
            large = large,
            showActions = !chaptersBesidePlayer,
            centered = chaptersBesidePlayer && contentWidth.isSpecified,
          )
          if (!chaptersBesidePlayer && player.activeChapterIndex in player.chapters.indices) {
            PlaybackOptions.Chapter(player = player, focusRequester = listButtons.chapterLink) {
              listButtons.opener = listButtons.chapterLink
              onPanel(Panel.CHAPTERS)
            }
          } else {
            Spacer(Modifier.height(16.dp))
          }
          PlaybackControls.Seek(
            progress = progress,
            chapters = player.chapters,
            activeChapterIndex = player.activeChapterIndex,
            modifier = Modifier.fillMaxWidth(),
          )
        }
        if (chaptersBesidePlayer) {
          ChapterTransport(
            player = player,
            large = large,
            inlineSpeed = contentWidth.isSpecified,
            onSpeed = { onPanel(Panel.SPEED) },
          )
        } else {
          PlaybackControls.Transport(player = player, large = large)
        }
        if (player.error != null) {
          Text(
            stringResource(Res.string.playback_failed),
            color = AppTheme.colorScheme.error,
            modifier = Modifier.testTag("playback-error"),
          )
        }
        if (!chaptersBesidePlayer) {
          PlaybackOptions.Actions(
            player = player,
            onSelect = { selection ->
              listButtons.opener = listButtons.actions[selection]
              onPanel(selection)
            },
            listButtons = listButtons.actions,
          )
        }
      }
    }
  }

  /** Keep speed beside the transport when the cover sits above it and there is room. */
  @Composable
  private fun ChapterTransport(
    player: PlaybackPresenterImpl.PlayerModel,
    large: Boolean,
    inlineSpeed: Boolean,
    onSpeed: () -> Unit,
  ) {
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
      if (inlineSpeed && maxWidth >= 480.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Box(Modifier.weight(1f)) { PlaybackControls.Transport(player = player, large = large) }
          PlaybackSpeedControls.Button(
            player = player,
            onClick = onSpeed,
            modifier = Modifier.width(80.dp),
          )
        }
      } else {
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
          PlaybackControls.Transport(player = player, large = large)
          OutlinedButton(
            onClick = onSpeed,
            enabled = PlaybackControls.inputEnabled(expanded = true),
            modifier = Modifier.testTag("playback-speed"),
          ) {
            Text(PlaybackSpeed.format(player.speed), style = AppTheme.typography.titleMedium)
            Spacer(Modifier.width(8.dp))
            Icon(
              imageVector = Icons.Default.KeyboardArrowDown,
              contentDescription = stringResource(Res.string.playback_speed),
            )
          }
        }
      }
    }
  }

  @Composable
  private fun PlayerHeader(
    tablet: Boolean,
    showProfile: Boolean,
    landscape: Boolean,
    onMore: () -> Unit,
    onOpenSettings: (() -> Unit)?,
  ) {
    val onCollapse = LocalCollapsePlayback.current
    val onProfile: () -> Unit = {
      onCollapse()
      onOpenSettings?.invoke()
    }
    val transition = LocalPlaybackTransition.current
    val fade =
      with(transition) {
        if (this == null) Modifier else Modifier.fade(expanded = true, startFraction = 0.5f)
      }
    TopAppBar(
      title = {
        Text(
          text = stringResource(Res.string.now_playing),
          modifier = Modifier.padding(start = if (tablet) 24.dp else 16.dp),
          style = if (tablet) AppTheme.typography.titleLarge else AppTheme.typography.headlineSmall,
        )
      },
      navigationIcon = {
        IconButton(onClick = onCollapse, modifier = Modifier.testTag("playback-collapse")) {
          Icon(
            imageVector = Icons.Default.KeyboardArrowDown,
            contentDescription = stringResource(Res.string.collapse_player),
            modifier = Modifier.size(32.dp),
          )
        }
      },
      actions = {
        if (showProfile && landscape) {
          ProfileButton(onClick = onProfile, enabled = onOpenSettings != null)
        }
        IconButton(
          onClick = onMore,
          modifier = Modifier.testTag("playback-more"),
        ) {
          Icon(
            Icons.Default.MoreVert,
            contentDescription = stringResource(Res.string.more_options),
            modifier = Modifier.size(32.dp),
          )
        }
        if (showProfile && !landscape) {
          ProfileButton(onClick = onProfile, enabled = onOpenSettings != null)
        }
      },
      modifier = fade.padding(horizontal = if (tablet) 16.dp else 0.dp).testTag("playback-header"),
      colors =
        TopAppBarDefaults.topAppBarColors(
          containerColor = AppTheme.colorScheme.surface,
          titleContentColor = AppTheme.colorScheme.onSurface,
          navigationIconContentColor = AppTheme.colorScheme.primary,
        ),
      windowInsets = WindowInsets(0),
    )
  }

  /** The two ways to open Chapters can be far apart on a scrolling player. */
  private class ListButtons {
    val actions = mapOf(Panel.QUEUE to FocusRequester(), Panel.CHAPTERS to FocusRequester())
    val chapterLink = FocusRequester()
    var opener: FocusRequester? = null
    var restorePending by mutableStateOf(false)

    /** Wait for the player to recreate the controls hidden by the chapter pane. */
    @Composable
    fun RestoreFocus(player: PlaybackPresenterImpl.PlayerModel) {
      if (restorePending) {
        LaunchedEffect(Unit) {
          // Playback may have passed the end of the chapter while the list was open.
          if (opener == chapterLink && player.activeChapterIndex !in player.chapters.indices) {
            actions.getValue(Panel.CHAPTERS).requestFocus()
          } else {
            opener?.requestFocus()
          }
          restorePending = false
        }
      }
    }
  }
}
