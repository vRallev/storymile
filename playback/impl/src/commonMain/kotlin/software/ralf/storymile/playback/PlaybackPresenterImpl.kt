package software.ralf.storymile.playback

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.structuralEqualityPolicy
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import kotlin.math.roundToInt
import kotlin.time.Duration
import software.ralf.app.platform.presenter.BaseModel
import software.ralf.storymile.player.Player
import software.ralf.storymile.podcast.EpisodeChapter
import software.ralf.storymile.podcast.EpisodeChapterRepository
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.podcast.QueueRepository
import software.ralf.storymile.podcast.QueuedEpisode
import software.ralf.storymile.podcast.SavedEpisode
import software.ralf.storymile.podcast.SavedEpisodeRepository
import software.ralf.storymile.sleeptimer.SleepTimer
import software.ralf.storymile.user.LocalOpenSettings
import software.ralf.storymile.user.UserScope
import software.ralf.storymile.util.HtmlDescription
import software.ralf.storymile.util.mapStateFlow

@Inject
@ContributesBinding(UserScope::class)
class PlaybackPresenterImpl(
  private val player: Player,
  private val queue: QueueRepository,
  private val savedEpisodes: SavedEpisodeRepository,
  private val chapterRepository: EpisodeChapterRepository,
  private val sleepTimer: SleepTimer,
) : PlaybackPresenter {
  @Composable
  override fun present(input: Unit): Model {
    val audio by
      remember(player) {
          player.state.mapStateFlow { DisplayState(it) }
        }
        .collectAsState()
    val current = audio.episode ?: return Model(collapsed = null, expanded = null)
    val chapterState = remember(current) { chapterRepository.chapters(current) }
    // Reset the collected value immediately so the next episode never shows the previous list.
    val chapters by key(chapterState) { chapterState.collectAsState() }
    val timer by sleepTimer.state.collectAsState()
    val saved = savedEpisodes.episodes.collectAsState()
    // Playback ticks do not change membership. Only a new episode or saved list needs a lookup.
    val isBookmarked by
      remember(current.feedUrl, current.episode.id) {
        derivedStateOf(structuralEqualityPolicy()) {
          saved.value?.any { it.feedUrl == current.feedUrl && it.episode.id == current.episode.id }
        }
      }
    val description =
      remember(current.episode.description) {
        HtmlDescription.plainText(current.episode.description)
      }

    val skipMillis = audio.skipIntervalSeconds * 1_000L
    val progress =
      SeekModel(
        episodeKey = current.episodeKey,
        positionSeconds = audio.positionSeconds,
        durationSeconds = audio.durationSeconds,
        seekablePositionSeconds = audio.seekablePositionSeconds,
        seekRequestId = audio.seekRequestId,
        error = audio.error,
        onSeek = { seconds -> seek(current) { seconds * 1_000L } },
      )
    val controls =
      PlayerModel(
        currentEpisode = current,
        isPlaying = audio.isPlaying,
        isBuffering = audio.isBuffering,
        speed = audio.speed,
        useDefaultSpeed = audio.useDefaultSpeed,
        skipIntervalSeconds = audio.skipIntervalSeconds,
        queuedEpisodes = audio.queuedEpisodes,
        chapters = chapters,
        activeChapterIndex = activeChapterIndex(chapters),
        onChapter = { chapter ->
          val _ = seek(current) { chapter.start.inWholeMilliseconds }
        },
        onPlayPause = { player.togglePlayback() },
        onSkipBack = { seek(current) { it - skipMillis } },
        onSkipForward = { seek(current) { it + skipMillis } },
        onSpeed = { selectShowSpeed(feedUrl = current.feedUrl, speed = it) },
        onUseDefaultSpeedChange = { useDefault ->
          // Turning inheritance off pins the rate that is currently in effect.
          selectShowSpeed(
            feedUrl = current.feedUrl,
            speed = if (useDefault) null else player.state.value.speed,
          )
        },
        onEpisode = ::selectEpisode,
        onReorder = { episode, target -> reorder(episode = episode, target = target) },
        error = audio.error,
        description = description,
        isBookmarked = isBookmarked == true,
        onBookmark =
          isBookmarked?.let { bookmarked ->
            { setBookmarked(episode = current, bookmarked = !bookmarked) }
          },
      )
    // Keep the controls and queue stable when only playback progress or the timer changes.
    val model = remember(controls) { controls }
    return Model(
      collapsed = BarModel(player = model, progress = progress),
      expanded =
        ScreenModel(
          player = model,
          progress = progress,
          sleepTimer =
            SleepTimerModel(
              state = timer,
              onStart = { sleepTimer.start(it) },
              onEndOfEpisode = {
                // A tap on the previous episode must not stop the next one.
                if (player.state.value.episode?.episodeKey == current.episodeKey) {
                  sleepTimer.endOfEpisode()
                }
              },
              onExtend = { sleepTimer.extend(it) },
              onCancel = { sleepTimer.cancel() },
            ),
          onOpenSettings = LocalOpenSettings.current,
        ),
    )
  }

  /** Follow fractional chapter boundaries without redrawing the player on every audio tick. */
  @Composable
  private fun activeChapterIndex(chapters: List<EpisodeChapter>): Int {
    if (chapters.isEmpty()) {
      return -1
    }
    val index =
      remember(chapters) {
        player.state.mapStateFlow { state ->
          chapters.chapterIndexAt(state.requestedSeekPositionMillis ?: state.positionMillis)
        }
      }
    return key(index) { index.collectAsState().value }
  }

  private fun selectEpisode(episode: QueuedEpisode) {
    val state = player.state.value
    // Auto-advance may have selected this row since it was rendered. Keep its playback position.
    if (state.episode?.episodeKey != episode.episodeKey) {
      state.queuedEpisodes.findEpisode(episode)?.let { player.play(it) }
    }
  }

  private fun reorder(episode: QueuedEpisode, target: QueuedEpisode) {
    // Both rows can move, refresh, or leave the queue during a drag.
    val episodes = player.state.value.queuedEpisodes
    queue.move(
      episode = episodes.findEpisode(episode) ?: return,
      target = episodes.findEpisode(target) ?: return,
    )
  }

  private fun List<QueuedEpisode>.findEpisode(episode: QueuedEpisode): QueuedEpisode? = find {
    it.episodeKey == episode.episodeKey
  }

  private fun setBookmarked(episode: QueuedEpisode, bookmarked: Boolean) {
    val entry =
      SavedEpisode(
        feedUrl = episode.feedUrl,
        podcastTitle = episode.podcastTitle,
        artworkUrl = episode.artworkUrl,
        episode = episode.episode,
      )
    if (bookmarked) {
      savedEpisodes.save(entry)
    } else {
      savedEpisodes.remove(entry)
    }
  }

  /** A delayed slider release or skip belongs to the episode shown by the control. */
  private inline fun seek(episode: QueuedEpisode, targetMillis: (Long) -> Long): Int? {
    val state = player.state.value
    if (state.episode?.episodeKey != episode.episodeKey) {
      return null
    }
    val position = state.requestedSeekPositionMillis ?: state.positionMillis
    player.seekTo(targetMillis(position))
    return player.state.value.seekRequestId.takeUnless { it == state.seekRequestId }
  }

  private fun selectShowSpeed(feedUrl: String, speed: Float?) {
    // Auto-advance can select another show before an in-flight slider event arrives.
    if (player.state.value.episode?.feedUrl != feedUrl) {
      return
    }
    if (speed == null) {
      player.useDefaultSpeed()
    } else {
      player.setSpeed(speed)
    }
  }

  private data class DisplayState(
    val episode: QueuedEpisode?,
    val queuedEpisodes: List<QueuedEpisode>,
    val positionSeconds: Int,
    val durationSeconds: Int?,
    val seekablePositionSeconds: Int,
    val seekRequestId: Int,
    val isPlaying: Boolean,
    val isBuffering: Boolean,
    val speed: Float,
    val useDefaultSpeed: Boolean,
    val skipIntervalSeconds: Int,
    val error: String?,
  ) {
    constructor(
      state: Player.State,
      positionMillis: Long = state.requestedSeekPositionMillis ?: state.positionMillis,
    ) : this(
      episode = state.episode,
      queuedEpisodes = state.queuedEpisodes,
      positionSeconds = (positionMillis / 1_000).toInt(),
      // A pending seek may lead the transport's current duration.
      durationSeconds =
        state.durationMillis
          .takeIf { it > 0 && it >= positionMillis }
          ?.let {
            if (state.isDurationEstimated) (it / 1_000.0).roundToInt() else (it / 1_000).toInt()
          },
      seekablePositionSeconds = (state.seekablePositionMillis / 1_000).toInt(),
      seekRequestId = state.seekRequestId,
      isPlaying = state.playWhenReady || state.isPlaying,
      isBuffering =
        state.playWhenReady &&
          !state.isPlaying &&
          !state.isPlaybackSuppressed &&
          !state.isComplete &&
          state.error == null,
      speed = state.speed,
      useDefaultSpeed = state.useDefaultSpeed,
      skipIntervalSeconds = state.skipIntervalSeconds,
      error = state.error,
    )
  }

  data class PlayerModel(
    val currentEpisode: QueuedEpisode,
    val isPlaying: Boolean,
    val isBuffering: Boolean,
    val speed: Float,
    val useDefaultSpeed: Boolean,
    val skipIntervalSeconds: Int,
    val queuedEpisodes: List<QueuedEpisode>,
    val onPlayPause: () -> Unit,
    val onSkipBack: () -> Unit,
    val onSkipForward: () -> Unit,
    val onSpeed: (Float) -> Unit,
    val onUseDefaultSpeedChange: (Boolean) -> Unit,
    val onEpisode: (QueuedEpisode) -> Unit,
    val onReorder: (episode: QueuedEpisode, target: QueuedEpisode) -> Unit,
    val error: String? = null,
    val description: String? = null,
    val isBookmarked: Boolean = false,
    val isDownloaded: Boolean = false,
    val chapters: List<EpisodeChapter>,
    val activeChapterIndex: Int,
    val onBookmark: (() -> Unit)? = null,
    val onDownload: (() -> Unit)? = null,
    val onChapter: (EpisodeChapter) -> Unit,
  ) {
    val title: String
      get() = currentEpisode.episode.title

    val showTitle: String
      get() = currentEpisode.podcastTitle

    val artworkUrl: String?
      get() = currentEpisode.artworkUrl
  }

  data class SeekModel(
    val episodeKey: EpisodeKey,
    val positionSeconds: Int,
    val durationSeconds: Int?,
    val seekablePositionSeconds: Int,
    val seekRequestId: Int,
    val error: String?,
    val onSeek: (Int) -> Int?,
  ) {
    /** Keeps previously reached audio on the slider when the total is unknown. */
    val seekEndSeconds: Int
      get() = durationSeconds ?: maxOf(seekablePositionSeconds, positionSeconds)
  }

  /** The button and sheet share a timer that continues after the sheet closes. */
  data class SleepTimerModel(
    val state: SleepTimer.State,
    val onStart: (Duration) -> Unit,
    val onEndOfEpisode: () -> Unit,
    val onExtend: (Duration) -> Unit,
    val onCancel: () -> Unit,
  )

  data class BarModel(val player: PlayerModel, val progress: SeekModel) : BaseModel

  data class ScreenModel(
    val player: PlayerModel,
    val progress: SeekModel,
    val sleepTimer: SleepTimerModel,
    val onOpenSettings: (() -> Unit)? = null,
  ) : BaseModel

  /** Renderer-only state and actions stay shared while the playback layer expands or collapses. */
  data class Model(override val collapsed: BarModel?, override val expanded: ScreenModel?) :
    PlaybackPresenter.Model
}

/** Returns the chapter containing the playback or preview position, or -1 in a gap. */
internal fun List<EpisodeChapter>.chapterIndexAt(positionMillis: Long): Int {
  val match = binarySearch { it.start.inWholeMilliseconds.compareTo(positionMillis) }
  // An absent key encodes the insertion point. The preceding marker owns this position.
  val candidate = if (match >= 0) match else -match - 2
  val end = getOrNull(candidate)?.end
  return if (end != null && positionMillis >= end.inWholeMilliseconds) -1 else candidate
}
