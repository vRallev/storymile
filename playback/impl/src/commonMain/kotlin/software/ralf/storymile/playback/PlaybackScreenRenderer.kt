package software.ralf.storymile.playback

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import software.ralf.storymile.playback.impl.generated.resources.Res
import software.ralf.storymile.playback.impl.generated.resources.collapse_player
import software.ralf.storymile.playback.impl.generated.resources.more_options
import software.ralf.storymile.playback.impl.generated.resources.now_playing
import software.ralf.storymile.playback.impl.generated.resources.playback_failed
import software.ralf.storymile.screen.LocalScreenSize
import software.ralf.storymile.screen.ScreenSize
import software.ralf.storymile.templates.LocalCollapsePlayback
import software.ralf.storymile.templates.LocalPlaybackTransition
import software.ralf.storymile.theme.AppTheme

@ContributesRenderer
class PlaybackScreenRenderer : ComposeRenderer<PlaybackPresenterImpl.ScreenModel>() {
  @Composable
  override fun Compose(model: PlaybackPresenterImpl.ScreenModel, modifier: Modifier) {
    var panel by remember { mutableStateOf<PlaybackOptions.Panel?>(null) }
    val player = model.player
    val queueOpen = panel == PlaybackOptions.Panel.QUEUE
    val paneProgress = remember { Animatable(0f) }
    val listState = rememberLazyListState()
    val queueButton = remember { FocusRequester() }
    var returnToQueueButton by remember { mutableStateOf(false) }
    val close = { panel = null }
    val closeQueue = {
      close()
      returnToQueueButton = true
    }
    BoxWithConstraints(modifier.fillMaxSize()) {
      val pane = queuePaneWidth(maxWidth = maxWidth, open = queueOpen, progress = paneProgress)
      val paneOpen = queueOpen && pane != null
      LaunchedEffect(returnToQueueButton, pane == null) {
        if (returnToQueueButton && pane == null) {
          // Switching player layouts can recreate the Queue button. Focus it after the new layout.
          queueButton.requestFocus()
          returnToQueueButton = false
        }
      }
      Row(
        Modifier.fillMaxSize().onKeyEvent {
          if (paneOpen && it.key == Key.Escape && it.type == KeyEventType.KeyDown) {
            closeQueue()
            true
          } else false
        },
      ) {
        Player(
          model = model,
          modifier = Modifier.weight(1f),
          paneProgress = { paneProgress.value },
          queueButton = queueButton,
          onPanel = { selection ->
            returnToQueueButton = false
            if (selection == PlaybackOptions.Panel.QUEUE && !queueOpen) {
              val currentIndex =
                player.queuedEpisodes.indexOfFirst {
                  it.episodeKey == player.currentEpisode.episodeKey
                }
              // Show the preceding row for context. Keep the viewport when the queue order changes.
              listState.requestScrollToItem(index = (currentIndex - 1).coerceAtLeast(0))
            }
            panel = if (selection == panel) null else selection
          },
        )
        if (pane != null) {
          QueuePane(
            player = player,
            pane = pane,
            open = queueOpen,
            listState = listState,
            onClose = closeQueue,
            modifier = Modifier.queuePaneMotion { paneProgress.value },
          )
        }
      }
      if (queueOpen && pane == null) {
        PlaybackQueueSheet(
          player = player,
          listState = listState,
          onClose = closeQueue,
        )
      }
    }
    PlaybackOptions.Dialog(panel = panel, player = player, expanded = true, onDismiss = close)
  }

  /** Keeps the queue measured at its full width until the closing animation finishes. */
  @Composable
  private fun queuePaneWidth(
    maxWidth: Dp,
    open: Boolean,
    progress: Animatable<Float, AnimationVector1D>,
  ): PlaybackQueuePaneWidth? {
    val visible by remember { derivedStateOf { progress.value > 0f } }
    val pane = if (open || visible) playbackQueuePaneWidth(maxWidth) else null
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

  /** Ignore queue actions once dismissal starts, even while the last rows are still visible. */
  @Composable
  private fun QueuePane(
    player: PlaybackPresenterImpl.PlayerModel,
    pane: PlaybackQueuePaneWidth,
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
      PlaybackQueue(
        episodes = player.queuedEpisodes,
        currentEpisode = player.currentEpisode,
        onEpisode = if (open) player.onEpisode else { _ -> },
        onReorder = if (open) player.onReorder else { _, _ -> },
        listState = listState,
        onClose = {
          if (open) {
            onClose()
          }
        },
        showCloseButton = true,
        modifier =
          Modifier.width(pane.queueWidth)
            .fillMaxHeight()
            .background(AppTheme.colorScheme.surfaceContainerLowest)
            .testTag("playback-queue-pane")
            .padding(top = 8.dp),
      )
    }
    LocalBackGestureDispatcherPresenter.current?.PredictiveBackHandlerPresenter(
      enabled = open,
    ) { progress ->
      progress.collect {}
      onClose()
    }
  }

  /** Reveals the queue from the trailing edge without rewrapping its rows. */
  @Composable
  private fun Modifier.queuePaneMotion(progress: () -> Float): Modifier {
    val playback = LocalPlaybackTransition.current
    return clipToBounds().layout { measurable, constraints ->
      val content = measurable.measure(constraints)
      val width = (content.width * progress()).roundToInt()
      layout(width = width, height = content.height) {
        // Move only the queue during collapse. Resizing the player would move the shared controls'
        // expanded endpoints while they travel to the mini-player.
        val expansion = playback?.fraction ?: 1f
        content.placeRelative(x = (width * (1f - expansion)).roundToInt(), y = 0)
      }
    }
  }

  /** Fits the same playback controls into the space left beside the queue. */
  @Composable
  private fun Player(
    model: PlaybackPresenterImpl.ScreenModel,
    modifier: Modifier,
    paneProgress: () -> Float,
    queueButton: FocusRequester,
    onPanel: (PlaybackOptions.Panel) -> Unit,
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
          onMore = { onPanel(PlaybackOptions.Panel.INFO) },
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
              minOf(
                (maxWidth - spacing * 2) * 0.44f,
                (maxHeight - 24.dp).coerceAtLeast(0.dp),
                (maxWidth - spacing * 3 - 220.dp).coerceAtLeast(0.dp),
              )
            Row(
              Modifier.fillMaxSize().padding(horizontal = spacing),
              horizontalArrangement = Arrangement.spacedBy(spacing),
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
                queueButton = queueButton,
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
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
              // Measure the controls first, then fit the artwork into the remaining height.
              BoxWithConstraints(Modifier.weight(1f, fill = false)) {
                PlaybackArtwork(
                  modifier = Modifier.size(minOf(available, maxHeight)),
                  artworkUrl = model.player.artworkUrl,
                )
              }
              Spacer(Modifier.height(20.dp))
              PlayerDetails(
                player = model.player,
                progress = model.progress,
                large = tablet,
                modifier =
                  fade
                    .fillMaxWidth()
                    .verticalScroll(controlsScroll)
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 24.dp),
                contentWidth = available,
                queueButton = queueButton,
                onPanel = onPanel,
              )
            }
          }
        }
      }
    }
  }

  @Composable
  private fun PlayerDetails(
    player: PlaybackPresenterImpl.PlayerModel,
    progress: PlaybackPresenterImpl.SeekModel,
    large: Boolean,
    modifier: Modifier,
    queueButton: FocusRequester,
    contentWidth: Dp = Dp.Unspecified,
    onPanel: (PlaybackOptions.Panel) -> Unit,
  ) {
    Column(
      modifier,
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      Column(
        if (contentWidth.isSpecified) Modifier.widthIn(max = contentWidth)
        else Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        PlaybackControls.Details(player, large)
        PlaybackControls.Seek(progress = progress, modifier = Modifier.fillMaxWidth())
        PlaybackControls.Transport(player, large)
        if (player.error != null) {
          Text(
            stringResource(Res.string.playback_failed),
            color = AppTheme.colorScheme.error,
            modifier = Modifier.testTag("playback-error"),
          )
        }
        PlaybackOptions.Actions(
          player = player,
          onSelect = onPanel,
          queueButton = queueButton,
        )
      }
      if (player.onChapter != null && player.activeChapterIndex in player.chapters.indices) {
        PlaybackOptions.Chapter(player) { onPanel(PlaybackOptions.Panel.CHAPTERS) }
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
}
