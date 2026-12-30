package software.ralf.storymile.episodedetails

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.structuralEqualityPolicy
import kotlinx.coroutines.flow.StateFlow
import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.backstack.nav3.LocalBackstackScope
import software.ralf.app.platform.presenter.backstack.nav3.requireNotNull
import software.ralf.storymile.downloads.DownloadGate
import software.ralf.storymile.downloads.DownloadRepository
import software.ralf.storymile.downloads.EpisodeDownloadAction
import software.ralf.storymile.downloads.episodeDownloadAction
import software.ralf.storymile.player.Player
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.QueueRepository
import software.ralf.storymile.podcast.SavedEpisodeRepository
import software.ralf.storymile.podcastshows.LocalOpenShow
import software.ralf.storymile.user.LocalOpenSettings

class EpisodeDetailsPresenterImpl(
  private val details: EpisodeSnapshot,
  private val player: Player,
  private val downloads: DownloadRepository,
  private val downloadGate: DownloadGate,
  private val queue: QueueRepository,
  private val savedEpisodes: SavedEpisodeRepository,
) : EpisodeDetailsPresenter<EpisodeDetailsPresenterImpl.Model> {
  @Composable
  override fun present(input: Unit): Model {
    val backstack = LocalBackstackScope.requireNotNull()
    val queued = queue.episodes.membership()
    val saved = savedEpisodes.episodes.membership()
    val download by
      key(details) {
        val scope = rememberCoroutineScope()
        remember(scope) {
            downloads.episodeDownloadAction(episode = details, gate = downloadGate, scope = scope)
          }
          .collectAsState()
      }
    return Model(
      details = details,
      onPlayNow = { player.play(details) },
      onToggleQueue = {
        when (queued) {
          null -> Unit
          true -> queue.remove(details)
          false -> queue.save(details)
        }
      },
      onToggleSave = {
        when (saved) {
          null -> Unit
          true -> savedEpisodes.remove(details)
          false -> savedEpisodes.save(details)
        }
      },
      download = download,
      onMore = {},
      onBack = { backstack.pop() },
      onOpenShow = LocalOpenShow.current?.let { open -> { open(details) } },
      onOpenSettings = LocalOpenSettings.current,
      isQueued = queued == true,
      queueEnabled = queued != null,
      isSaved = saved == true,
      saveEnabled = saved != null,
    )
  }

  /** Null disables the action until the repository loads. Ignore changes to other episodes. */
  @Composable
  private fun StateFlow<List<EpisodeSnapshot>?>.membership(): Boolean? {
    val episodes = collectAsState()
    return remember(episodes, details.episodeKey) {
        derivedStateOf(structuralEqualityPolicy()) {
          episodes.value?.any { it.episodeKey == details.episodeKey }
        }
      }
      .value
  }

  /** Renderer state retains the selected episode snapshot. */
  data class Model(
    val details: EpisodeSnapshot,
    val onPlayNow: () -> Unit,
    val onToggleQueue: () -> Unit,
    val onToggleSave: () -> Unit,
    val download: EpisodeDownloadAction?,
    val onMore: () -> Unit,
    val onBack: () -> Unit,
    val isQueued: Boolean = false,
    val queueEnabled: Boolean = true,
    val isSaved: Boolean = false,
    val saveEnabled: Boolean = true,
    val onOpenShow: (() -> Unit)? = null,
    val onOpenSettings: (() -> Unit)? = null,
  ) : BaseModel
}
