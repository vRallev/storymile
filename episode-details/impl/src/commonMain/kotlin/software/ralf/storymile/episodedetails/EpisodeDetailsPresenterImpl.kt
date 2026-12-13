package software.ralf.storymile.episodedetails

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.structuralEqualityPolicy
import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.backstack.nav3.LocalBackstackScope
import software.ralf.app.platform.presenter.backstack.nav3.requireNotNull
import software.ralf.storymile.player.Player
import software.ralf.storymile.podcast.EpisodeListRepository
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.QueueRepository
import software.ralf.storymile.podcast.SavedEpisodeRepository
import software.ralf.storymile.user.LocalOpenSettings

class EpisodeDetailsPresenterImpl(
  private val details: EpisodeSnapshot,
  private val player: Player,
  private val queue: QueueRepository,
  private val savedEpisodes: SavedEpisodeRepository,
) : EpisodeDetailsPresenter<EpisodeDetailsPresenterImpl.Model> {
  @Composable
  override fun present(input: Unit): Model {
    val backstack = LocalBackstackScope.requireNotNull()
    val queued = queue.membership()
    val saved = savedEpisodes.membership()
    return Model(
      details = details,
      onPlayNow = { player.play(details) },
      onToggleQueue = { queue.toggle(queued) },
      onToggleSave = { savedEpisodes.toggle(saved) },
      onDownload = {},
      onMore = {},
      onBack = { backstack.pop() },
      onOpenSettings = LocalOpenSettings.current,
      isQueued = queued == true,
      queueEnabled = queued != null,
      isSaved = saved == true,
      saveEnabled = saved != null,
    )
  }

  /** Ignore taps while the list is loading. */
  private fun EpisodeListRepository.toggle(member: Boolean?) {
    when (member) {
      null -> Unit
      true -> remove(details)
      false -> save(details)
    }
  }

  /** Null disables the action until the repository loads. Ignore changes to other episodes. */
  @Composable
  private fun EpisodeListRepository.membership(): Boolean? {
    val entries = episodes.collectAsState()
    return remember(entries, details.episodeKey) {
        derivedStateOf(structuralEqualityPolicy()) {
          entries.value?.any { it.episodeKey == details.episodeKey }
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
    val onDownload: () -> Unit,
    val onMore: () -> Unit,
    val onBack: () -> Unit,
    val isQueued: Boolean = false,
    val queueEnabled: Boolean = true,
    val isSaved: Boolean = false,
    val saveEnabled: Boolean = true,
    val onOpenSettings: (() -> Unit)? = null,
  ) : BaseModel
}
