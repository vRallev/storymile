package software.ralf.storymile.playback

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.EaseOutCirc
import androidx.compose.animation.core.EaseOutCubic
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.CheckCircleOutline
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import software.ralf.storymile.design.CrossfadeIcon
import software.ralf.storymile.design.DownloadedIndicator
import software.ralf.storymile.downloads.DownloadRepository.Status
import software.ralf.storymile.playback.PlaybackIconPainter.Glyph
import software.ralf.storymile.playback.PlaybackPresenterImpl.PlayerModel
import software.ralf.storymile.playback.PlaybackPresenterImpl.SeekModel
import software.ralf.storymile.playback.impl.generated.resources.Res
import software.ralf.storymile.playback.impl.generated.resources.buffering
import software.ralf.storymile.playback.impl.generated.resources.pause
import software.ralf.storymile.playback.impl.generated.resources.play
import software.ralf.storymile.playback.impl.generated.resources.playback_position
import software.ralf.storymile.playback.impl.generated.resources.remove_from_saved
import software.ralf.storymile.playback.impl.generated.resources.save_episode
import software.ralf.storymile.playback.impl.generated.resources.skip_back
import software.ralf.storymile.playback.impl.generated.resources.skip_forward
import software.ralf.storymile.playback.impl.generated.resources.unknown_duration
import software.ralf.storymile.podcast.EpisodeChapter
import software.ralf.storymile.screen.LocalScreenSize
import software.ralf.storymile.screen.ScreenSize
import software.ralf.storymile.templates.LocalPlaybackTransition
import software.ralf.storymile.theme.AppTheme

internal object PlaybackControls {
  // Move below the artwork early so the labels need little sideways travel on narrow screens.
  private val phoneLabelEasing = CubicBezierEasing(a = 0.15f, b = 1f, c = 0.6f, d = 1f)

  // Stay beside the labels until they pass above the button, then move toward the center.
  private val phonePlayEasing = CubicBezierEasing(a = 0.85f, b = 0f, c = 0.5f, d = 0.4f)

  // Clear the first letter of the title in the first few pixels of a drag.
  private val badgeEasing = CubicBezierEasing(a = 0f, b = 1f, c = 0f, d = 1f)

  /** Whether the player places artwork above the episode details. */
  private val ScreenSize.stacked: Boolean
    get() = width < 600.dp || width <= height

  @Composable
  fun Details(player: PlayerModel, large: Boolean) {
    val screen = LocalScreenSize.current
    val phone = screen.width < 600.dp
    val stacked = screen.stacked
    val horizontalArc =
      when {
        phone -> if (LocalLayoutDirection.current == LayoutDirection.Rtl) (-16).dp else 16.dp
        stacked -> screen.width * 0.1f
        else -> 0.dp
      }
    val verticalArc = if (!stacked) 0.dp else if (phone) 64.dp else 96.dp
    val arcEasing = if (phone) phoneLabelEasing else EaseOutCubic
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
      Column(Modifier.weight(1f)) {
        Label(
          player.title,
          key = "title",
          expanded = true,
          modifier = Modifier.fillMaxWidth(),
          style = if (large) AppTheme.typography.titleLarge else AppTheme.typography.headlineSmall,
          maxLines = 2,
          horizontalArc = horizontalArc,
          verticalArc = verticalArc,
          arcEasing = arcEasing,
        )
        Spacer(Modifier.height(4.dp))
        Label(
          player.showTitle,
          key = "subtitle",
          expanded = true,
          modifier = Modifier.fillMaxWidth(),
          color = AppTheme.colorScheme.onSurfaceVariant,
          style = if (large) AppTheme.typography.headlineSmall else AppTheme.typography.bodyLarge,
          maxLines = 1,
          horizontalArc = horizontalArc,
          verticalArc = verticalArc,
          arcEasing = arcEasing,
        )
      }
      val actions = Modifier.fadeDetailActions(phone)
      val saveAction =
        stringResource(
          if (player.isBookmarked) Res.string.remove_from_saved else Res.string.save_episode,
        )
      IconToggleButton(
        checked = player.isBookmarked,
        enabled = player.onBookmark != null,
        onCheckedChange = { player.onBookmark?.invoke() },
        modifier =
          actions.testTag("playback-bookmark").semantics { contentDescription = saveAction },
      ) {
        key(player.currentEpisode.episodeKey) {
          CrossfadeIcon(
            imageVector =
              if (player.isBookmarked) Icons.Default.Bookmark else Icons.Outlined.BookmarkBorder,
            modifier = Modifier.size(28.dp),
          )
        }
      }
      player.download?.let { action ->
        key(player.currentEpisode.episodeKey) {
          // Keep the shared icon placed for the whole drag, including the first frame.
          PlaybackDownloadButton(
            action = action,
            modifier = if (action.status is Status.Complete) Modifier else actions,
          )
        }
      }
    }
  }

  /** Clear the trailing edge before the play button passes the bookmark and download controls. */
  @Composable
  private fun Modifier.fadeDetailActions(phone: Boolean): Modifier {
    val transition = LocalPlaybackTransition.current
    if (!phone || transition == null) {
      return this
    }
    return with(transition) { this@fadeDetailActions.fade(expanded = true, startFraction = 0.8f) }
  }

  @Composable
  fun Labels(player: PlayerModel, modifier: Modifier = Modifier, compact: Boolean = false) {
    val titleStyle =
      if (compact) AppTheme.typography.titleSmall else AppTheme.typography.titleMedium
    Column(modifier) {
      Label(
        player.title,
        key = "title",
        expanded = false,
        modifier = Modifier.fillMaxWidth(),
        // Match the expanded title. Switching font weights mid-drag changes the width of each word.
        style = titleStyle.copy(fontWeight = FontWeight.Normal),
        maxLines = 1,
      )
      Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        if (player.download?.status is Status.Complete) {
          DownloadedIcon(expanded = false)
        }
        Label(
          player.showTitle,
          key = "subtitle",
          expanded = false,
          modifier = Modifier.fillMaxWidth(),
          style = AppTheme.typography.bodySmall,
          color = AppTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
        )
      }
    }
  }

  /** Move the badge to the checkmark without scaling the download button's touch target. */
  @Composable
  fun DownloadedIcon(expanded: Boolean) {
    val transition = LocalPlaybackTransition.current
    val stacked = LocalScreenSize.current.stacked
    val leading = if (LocalLayoutDirection.current == LayoutDirection.Rtl) 15.dp else (-15).dp
    SharedPart(
      key = "download-icon",
      expanded = expanded,
      shared = true,
      // Slip between the cover and title as they separate, then move ahead of the cover.
      horizontalEasing = EaseOutCubic,
      horizontalArc = if (stacked) leading else 0.dp,
      verticalArc = if (stacked) (-20).dp else (-40).dp,
      arcEasing = if (stacked) badgeEasing else EaseOutCirc,
    ) {
      if (!expanded) {
        DownloadedIndicator(Modifier.testTag("playback-download-icon-collapsed"))
      } else {
        // The expanded element draws both shapes during motion. Only the button announces them.
        val outline =
          with(transition) { if (this == null) Modifier else Modifier.fade(expanded = true) }
        Icon(
          imageVector = Icons.Default.CheckCircleOutline,
          contentDescription = null,
          tint = AppTheme.colorScheme.primary,
          modifier = Modifier.size(30.dp).testTag("playback-download-icon-expanded").then(outline),
        )
        if (transition != null) {
          with(transition) {
            DownloadedIndicator(
              Modifier.matchParentSize().clearAndSetSemantics {}.fade(expanded = false),
            )
          }
        }
      }
    }
  }

  @Composable
  fun Seek(
    progress: SeekModel,
    modifier: Modifier = Modifier,
    chapters: List<EpisodeChapter> = emptyList(),
    activeChapterIndex: Int = -1,
    onChapterPreview: (Int?) -> Unit = {},
    inline: Boolean = false,
    tag: String = "playback-seek",
    expanded: Boolean = true,
  ) {
    val screen = LocalScreenSize.current
    val inputEnabled = inputEnabled(expanded)
    var seekPreview by
      remember(progress.episodeKey, inputEnabled, progress.error) {
        mutableStateOf<SeekPreview?>(null)
      }
    val preview = seekPreview?.takeIf {
      it.requestId == null || it.requestId > progress.seekRequestId
    }
    if (preview != null) {
      // Share only chapter changes. A gap is -1, while null returns control to playback.
      val index = chapters.chapterIndexAt((preview.position * 1_000).roundToLong())
      DisposableEffect(index, onChapterPreview) {
        onChapterPreview(index)
        onDispose { onChapterPreview(null) }
      }
    }
    val position = preview?.position ?: progress.positionSeconds.toFloat()
    val elapsed = progress.elapsedSeconds(preview)
    val positionLabel = time(elapsed)
    // Freeze the media range while dragging, but keep both labels at the current speed.
    val seekEndSeconds = preview?.seekEndSeconds ?: progress.seekEndSeconds
    val duration = if (preview == null) progress.duration else preview.duration
    val durationLabel = progress.durationLabel(duration, elapsed)
    val shared = screen.category != ScreenSize.Category.PHONE || screen.width >= 1000.dp
    val suffix = if (expanded) "expanded" else "collapsed"
    val interaction = remember { MutableInteractionSource() }
    val description = stringResource(Res.string.playback_position)
    val slider: @Composable (Modifier) -> Unit = { sliderModifier ->
      val trackRange = 0f..seekEndSeconds.coerceAtLeast(1).toFloat()
      val sliderState =
        remember(trackRange) { SliderState(value = position, trackRange = trackRange) }
      sliderState.value = position
      Slider(
        state = sliderState,
        onValueChange = {
          if (inputEnabled) {
            seekPreview =
              SeekPreview(
                position = it,
                duration = duration,
                seekEndSeconds = seekEndSeconds,
              )
          }
        },
        onValueChangeFinished = {
          val drag = seekPreview?.takeIf { it.requestId == null }
          if (inputEnabled && drag != null) {
            // The presenter may publish the accepted seek on a later frame.
            seekPreview =
              progress.onSeek(drag.position.roundToInt())?.let { drag.copy(requestId = it) }
          }
        },
        modifier =
          sliderModifier.testTag(tag).semantics {
            contentDescription = description
            if (!inputEnabled) {
              hideFromAccessibility()
            }
          },
        interactionSource = interaction,
        thumb = {
          SharedPart("seek-thumb", expanded, shared, zIndexInOverlay = 1f) {
            // Keep the track geometry fixed when Material narrows the pressed thumb.
            Box(
              modifier = Modifier.size(16.dp).testTag("playback-seek-thumb-$suffix"),
              contentAlignment = Alignment.Center,
            ) {
              SliderDefaults.Thumb(
                interactionSource = interaction,
                thumbSize = DpSize(16.dp, 16.dp),
              )
            }
          }
        },
        track = { state ->
          SharedPart("seek-track", expanded, shared) {
            SliderDefaults.Track(
              state,
              modifier =
                Modifier.height(4.dp)
                  .testTag("playback-seek-track-$suffix")
                  .chapterTrack(
                    chapters = chapters,
                    activeIndex = activeChapterIndex,
                    durationSeconds = progress.durationSeconds?.takeIf { it == seekEndSeconds },
                  ),
              thumbTrackGapSize = 0.dp,
              drawStopIndicator = null,
            )
          }
        },
      )
    }
    if (inline) {
      Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Time(text = positionLabel, key = "position", expanded = expanded, shared = shared)
        slider(Modifier.weight(1f))
        Time(text = durationLabel, key = "duration", expanded = expanded, shared = shared)
      }
    } else {
      Column(modifier) {
        slider(Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
          Time(text = positionLabel, key = "position", expanded = expanded, shared = shared)
          Time(text = durationLabel, key = "duration", expanded = expanded, shared = shared)
        }
      }
    }
  }

  /** Cut gaps in the continuous Material track without snapping seeks to chapter boundaries. */
  @Composable
  private fun Modifier.chapterTrack(
    chapters: List<EpisodeChapter>,
    activeIndex: Int,
    durationSeconds: Int?,
  ): Modifier {
    // A seekable prefix grows during playback and cannot anchor chapter positions.
    if (chapters.isEmpty() || durationSeconds == null || durationSeconds <= 0) {
      return this
    }
    val highlight = AppTheme.colorScheme.primary.copy(alpha = 0.55f)
    val active = rememberUpdatedState(activeIndex)
    return remember(this, chapters, durationSeconds, highlight) {
      drawWithCache {
        val durationMillis = durationSeconds * 1_000L
        val rtl = layoutDirection == LayoutDirection.Rtl
        fun x(timeMillis: Long): Float {
          val offset = size.width * timeMillis.coerceIn(0L, durationMillis) / durationMillis
          return if (rtl) size.width - offset else offset
        }

        val gaps = Path()
        val halfGap = 2.dp.toPx()
        var previous = x(0L)
        for (chapter in chapters) {
          val center = x(chapter.start.inWholeMilliseconds)
          // Leave some track between nearby markers and at both ends, even on narrow screens.
          if (
            abs(center - previous) >= 4 * halfGap && abs(center - x(durationMillis)) >= 2 * halfGap
          ) {
            gaps.addRect(
              Rect(
                left = center - halfGap,
                top = 0f,
                right = center + halfGap,
                bottom = size.height,
              ),
            )
            previous = center
          }
        }
        onDrawWithContent {
          val index = active.value
          val current = chapters.getOrNull(index)
          val next = chapters.getOrNull(index + 1)?.start?.inWholeMilliseconds ?: durationMillis
          val end = current?.end?.inWholeMilliseconds?.coerceAtMost(next) ?: next
          clipPath(path = gaps, clipOp = ClipOp.Difference) {
            this@onDrawWithContent.drawContent()
            if (current != null) {
              drawLine(
                color = highlight,
                start = Offset(x = x(current.start.inWholeMilliseconds), y = center.y),
                end = Offset(x = x(end), y = center.y),
                strokeWidth = size.height,
              )
            }
          }
        }
      }
    }
  }

  /** Preview the same whole media second that onSeek will receive. */
  private fun SeekModel.elapsedSeconds(preview: SeekPreview?): Int {
    val position = preview?.position ?: return displayPositionSeconds
    return position.roundToInt().seconds.displaySeconds(displaySpeed)
  }

  @Composable
  private fun SeekModel.durationLabel(duration: Duration?, elapsed: Int): String {
    val total = duration ?: return stringResource(Res.string.unknown_duration)
    // A rounded estimate can be just behind the elapsed time at slow speeds.
    return time(maxOf(total.displaySeconds(displaySpeed), elapsed))
  }

  @Composable
  private fun Time(text: String, key: String, expanded: Boolean, shared: Boolean) {
    Label(
      text,
      key = key,
      expanded = expanded,
      style = AppTheme.typography.bodyMedium,
      color = AppTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.width(IntrinsicSize.Max),
      shared = shared,
      maxLines = 1,
      verticalArc =
        if (key != "duration") 0.dp
        else if (LocalScreenSize.current.width >= 1000.dp) (-56).dp else (-28).dp,
      horizontalArc =
        if (key == "duration" && LocalScreenSize.current.width < 1000.dp) (-72).dp else 0.dp,
    )
  }

  fun time(seconds: Int): String {
    val minutes = seconds / 60
    val remainder = seconds % 60
    return if (remainder in 0..9) "$minutes:0$remainder" else "$minutes:$remainder"
  }

  @Composable
  fun inputEnabled(expanded: Boolean): Boolean {
    val transition = LocalPlaybackTransition.current
    val enabled by
      remember(transition, expanded) {
        derivedStateOf {
          transition == null || transition.fraction == if (expanded) 1f else 0f
        }
      }
    return enabled
  }

  @Composable
  fun Transport(player: PlayerModel, large: Boolean) {
    Row(
      Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceEvenly,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Skip(player, forward = false)
      PlayPause(player, size = if (large) 112.dp else 84.dp)
      Skip(player, forward = true)
    }
  }

  @Composable
  fun Skip(player: PlayerModel, forward: Boolean, compact: Boolean = false) {
    val direction = if (forward) "forward" else "back"
    val shared = LocalScreenSize.current.width >= 1000.dp
    val expanded = !compact
    val suffix = if (expanded) "expanded" else "collapsed"
    val label = if (forward) Res.string.skip_forward else Res.string.skip_back
    val description = stringResource(label, player.skipIntervalSeconds)
    Box(Modifier.size(if (compact) 48.dp else 64.dp), contentAlignment = Alignment.Center) {
      SharedPart("$direction-button", expanded, shared, Modifier.matchParentSize()) {
        IconButton(
          onClick = if (forward) player.onSkipForward else player.onSkipBack,
          modifier =
            Modifier.fillMaxSize()
              .testTag("playback-${if (compact) "bar-" else ""}$direction")
              .semantics { contentDescription = description },
        ) {}
      }
      SharedPart("$direction-icon", expanded, shared) {
        SkipIcon(
          seconds = player.skipIntervalSeconds,
          forward = forward,
          size = if (compact) 28.dp else 48.dp,
          modifier = Modifier.testTag("playback-$direction-icon-$suffix"),
        )
      }
    }
  }

  /** Mirror only the arrow. The button announces the direction and interval together. */
  @Composable
  private fun SkipIcon(seconds: Int, forward: Boolean, size: Dp, modifier: Modifier) {
    Box(
      modifier = modifier.size(size).clearAndSetSemantics {},
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = Icons.Default.Replay,
        contentDescription = null,
        modifier = Modifier.fillMaxSize().scale(scaleX = if (forward) -1f else 1f, scaleY = 1f),
      )
      // Keep the digits inside the loop of the 24-unit icon at any system font scale.
      val digitSize = with(LocalDensity.current) { (size / 4).toSp() }
      Text(
        text = seconds.toString(),
        modifier = Modifier.offset(y = size / 12),
        style = AppTheme.typography.labelMedium,
        fontSize = digitSize,
        lineHeight = digitSize,
        fontWeight = FontWeight.Bold,
      )
    }
  }

  @Composable
  fun PlayPause(
    player: PlayerModel,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    tag: String = "playback-play-pause",
    expanded: Boolean = true,
  ) {
    val transition = LocalPlaybackTransition.current
    val actionGlyph = if (player.isPlaying) Glyph.Pause else Glyph.Play
    val glyph by
      produceState(initialValue = actionGlyph, key1 = actionGlyph, key2 = player.isBuffering) {
        // Let either Play or Pause fold into the boat after a sustained wait.
        value =
          if (player.isBuffering) {
            delay(300)
            Glyph.Boat
          } else {
            actionGlyph
          }
      }
    val buffering =
      if (player.isBuffering && glyph == Glyph.Boat) stringResource(Res.string.buffering) else null
    val button: @Composable BoxScope.() -> Unit = {
      CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        FilledIconButton(
          onClick = player.onPlayPause,
          modifier =
            Modifier.fillMaxSize().testTag(tag).semantics {
              if (buffering != null) {
                stateDescription = buffering
              }
            },
          shape = CircleShape,
        ) {
          PlayPauseIcon(
            glyph = glyph,
            contentDescription =
              stringResource(if (player.isPlaying) Res.string.pause else Res.string.play),
            modifier = Modifier.size(size * 0.5f),
          )
        }
      }
    }
    // Reserve touch target space outside the shared element's clipped bounds.
    val buttonModifier = modifier.minimumInteractiveComponentSize().size(size)
    if (transition == null) {
      Box(buttonModifier, content = button)
    } else {
      transition.SharedElement(
        key = "play-pause",
        expanded = expanded,
        cornerSize = CornerSize(0.dp),
        horizontalEasing =
          if (LocalScreenSize.current.width < 600.dp) phonePlayEasing else LinearEasing,
        modifier = buttonModifier,
        content = button,
      )
    }
  }

  @Composable
  private fun Label(
    text: String,
    key: String,
    expanded: Boolean,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = AppTheme.colorScheme.onSurface,
    shared: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    verticalArc: Dp = 0.dp,
    horizontalArc: Dp = 0.dp,
    arcEasing: Easing = LinearEasing,
  ) {
    val transition = LocalPlaybackTransition.current
    val label: @Composable BoxScope.() -> Unit = {
      Text(
        text,
        modifier = Modifier.testTag("playback-$key-${if (expanded) "expanded" else "collapsed"}"),
        style = style,
        color = color,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
      )
    }
    if (transition == null || !shared) {
      Box(modifier, content = label)
    } else {
      transition.SharedText(
        key = key,
        expanded = expanded,
        text = text,
        style = style.copy(color = color),
        modifier = modifier,
        maxLines = maxLines,
        verticalArc = verticalArc,
        horizontalArc = horizontalArc,
        arcEasing = arcEasing,
        content = label,
      )
    }
  }

  @Composable
  private fun SharedPart(
    key: String,
    expanded: Boolean,
    shared: Boolean,
    modifier: Modifier = Modifier,
    zIndexInOverlay: Float = 0f,
    horizontalEasing: Easing = LinearEasing,
    horizontalArc: Dp = 0.dp,
    verticalArc: Dp = 0.dp,
    arcEasing: Easing = LinearEasing,
    content: @Composable BoxScope.() -> Unit,
  ) {
    val transition = LocalPlaybackTransition.current
    if (transition == null || !shared) {
      Box(modifier, propagateMinConstraints = true, content = content)
    } else {
      transition.SharedElement(
        key = key,
        expanded = expanded,
        cornerSize = CornerSize(0.dp),
        modifier = modifier,
        zIndexInOverlay = zIndexInOverlay,
        horizontalEasing = horizontalEasing,
        horizontalArc = horizontalArc,
        verticalArc = verticalArc,
        arcEasing = arcEasing,
        content = content,
      )
    }
  }

  private data class SeekPreview(
    val position: Float,
    val duration: Duration?,
    val seekEndSeconds: Int,
    val requestId: Int? = null,
  )
}
