package software.ralf.storymile.playback

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.structuralEqualityPolicy
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import software.ralf.app.platform.presenter.BaseModel
import software.ralf.storymile.player.Player
import software.ralf.storymile.podcast.QueuedEpisode
import software.ralf.storymile.podcast.SavedEpisode
import software.ralf.storymile.podcast.SavedEpisodeRepository
import software.ralf.storymile.user.LocalOpenSettings
import software.ralf.storymile.user.UserScope
import software.ralf.storymile.util.HtmlDescription
import software.ralf.storymile.util.mapStateFlow

@Inject
@ContributesBinding(UserScope::class)
class PlaybackPresenterImpl(
  private val player: Player,
  private val savedEpisodes: SavedEpisodeRepository,
) : PlaybackPresenter {
  @Composable
  override fun present(input: Unit): Model {
    val audio by
      remember(player) {
          player.state.mapStateFlow { DisplayState(it) }
        }
        .collectAsState()
    val current = audio.episode ?: return Model(collapsed = null, expanded = null)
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

    val upcoming =
      remember(audio.upcomingEpisodes) {
        audio.upcomingEpisodes.map {
          Episode(
            title = it.episode.title,
            showTitle = it.podcastTitle,
            durationSeconds = it.episode.duration?.inWholeSeconds?.toInt() ?: 0,
          )
        }
      }
    val model =
      PlayerModel(
        episodeKey = current.feedUrl to current.episode.id,
        title = current.episode.title,
        showTitle = current.podcastTitle,
        positionSeconds = audio.positionSeconds,
        durationSeconds = audio.durationSeconds,
        seekRequestId = audio.seekRequestId,
        isPlaying = audio.isPlaying,
        isBuffering = audio.isBuffering,
        speed = audio.speed,
        useDefaultSpeed = audio.useDefaultSpeed,
        queue = upcoming,
        onPlayPause = { player.togglePlayback() },
        onSeek = { requestSeek(it) },
        onSkipBack = { seekBy(-15_000) },
        onSkipForward = { seekBy(30_000) },
        onSpeed = { selectShowSpeed(feedUrl = current.feedUrl, speed = it) },
        onUseDefaultSpeedChange = { useDefault ->
          // Turning inheritance off pins the rate that is currently in effect.
          selectShowSpeed(
            feedUrl = current.feedUrl,
            speed = if (useDefault) null else player.state.value.speed,
          )
        },
        onEpisode = { index -> audio.upcomingEpisodes.getOrNull(index)?.let { player.play(it) } },
        error = audio.error,
        description = description,
        artworkUrl = current.artworkUrl,
        isBookmarked = isBookmarked == true,
        onBookmark =
          isBookmarked?.let { bookmarked ->
            { setBookmarked(episode = current, bookmarked = !bookmarked) }
          },
      )
    return Model(
      collapsed = BarModel(model),
      expanded = ScreenModel(player = model, onOpenSettings = LocalOpenSettings.current),
    )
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

  private fun requestSeek(positionSeconds: Int): Int? {
    val previousRequest = player.state.value.seekRequestId
    player.seekTo(positionSeconds.toLong() * 1_000)
    return player.state.value.seekRequestId.takeUnless { it == previousRequest }
  }

  private fun seekBy(offsetMillis: Long) {
    val state = player.state.value
    val position = state.requestedSeekPositionMillis ?: state.positionMillis
    player.seekTo(position + offsetMillis)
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
    val upcomingEpisodes: List<QueuedEpisode>,
    val positionSeconds: Int,
    val durationSeconds: Int,
    val seekRequestId: Int,
    val isPlaying: Boolean,
    val isBuffering: Boolean,
    val speed: Float,
    val useDefaultSpeed: Boolean,
    val error: String?,
  ) {
    constructor(
      state: Player.State,
    ) : this(
      episode = state.episode,
      upcomingEpisodes = state.upcomingEpisodes,
      positionSeconds =
        ((state.requestedSeekPositionMillis ?: state.positionMillis) / 1_000).toInt(),
      durationSeconds = (state.durationMillis / 1_000).toInt(),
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
      error = state.error,
    )
  }

  data class Chapter(val title: String, val startSeconds: Int)

  data class Episode(val title: String, val showTitle: String, val durationSeconds: Int)

  data class PlayerModel(
    val episodeKey: Pair<String, String>,
    val title: String,
    val showTitle: String,
    val positionSeconds: Int,
    val durationSeconds: Int,
    val seekRequestId: Int,
    val isPlaying: Boolean,
    val isBuffering: Boolean,
    val speed: Float,
    val useDefaultSpeed: Boolean,
    val queue: List<Episode>,
    val onPlayPause: () -> Unit,
    val onSeek: (Int) -> Int?,
    val onSkipBack: () -> Unit,
    val onSkipForward: () -> Unit,
    val onSpeed: (Float) -> Unit,
    val onUseDefaultSpeedChange: (Boolean) -> Unit,
    val onEpisode: (Int) -> Unit,
    val error: String? = null,
    val description: String? = null,
    val artworkUrl: String? = null,
    val isBookmarked: Boolean = false,
    val isDownloaded: Boolean = false,
    val sleepMinutes: Int? = null,
    val chapters: List<Chapter> = emptyList(),
    val activeChapterIndex: Int = -1,
    val onBookmark: (() -> Unit)? = null,
    val onDownload: (() -> Unit)? = null,
    val onSleep: ((Int?) -> Unit)? = null,
    val onChapter: ((Int) -> Unit)? = null,
  )

  data class BarModel(val player: PlayerModel) : BaseModel

  data class ScreenModel(val player: PlayerModel, val onOpenSettings: (() -> Unit)? = null) :
    BaseModel

  /** Renderer-only state and actions stay shared while the playback layer expands or collapses. */
  data class Model(override val collapsed: BarModel?, override val expanded: ScreenModel?) :
    PlaybackPresenter.Model
}
