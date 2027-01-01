package software.ralf.storymile.episodedetails

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.structuralEqualityPolicy
import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.backstack.nav3.LocalBackstackScope
import software.ralf.app.platform.presenter.backstack.nav3.requireNotNull
import software.ralf.storymile.discovery.PodcastDiscoveryRepository
import software.ralf.storymile.downloads.DownloadGate
import software.ralf.storymile.downloads.DownloadRepository
import software.ralf.storymile.downloads.EpisodeDownloadAction
import software.ralf.storymile.downloads.episodeDownloadAction
import software.ralf.storymile.episodedetails.EpisodeLinkActions.CopyResult
import software.ralf.storymile.player.Player
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.QueueRepository
import software.ralf.storymile.podcast.SavedEpisodeRepository
import software.ralf.storymile.podcastshows.LocalOpenShow
import software.ralf.storymile.user.LocalOpenSettings
import software.ralf.storymile.util.mapStateFlow

class EpisodeDetailsPresenterImpl(
  private val details: EpisodeSnapshot,
  private val player: Player,
  private val downloads: DownloadRepository,
  private val downloadGate: DownloadGate,
  private val queue: QueueRepository,
  private val savedEpisodes: SavedEpisodeRepository,
  private val links: EpisodeLinkActions,
  private val catalog: PodcastDiscoveryRepository,
) : EpisodeDetailsPresenter<EpisodeDetailsPresenterImpl.Model> {
  @Composable
  override fun present(input: Unit): Model {
    val backstack = LocalBackstackScope.requireNotNull()
    val entries = queue.episodes.collectAsState()
    val queued = entries.membership()
    val saved = savedEpisodes.episodes.collectAsState().membership()
    val canPlayNext = canPlayNext(entries)
    val episodeLink = episodeLink()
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
      onPlayNext =
        if (canPlayNext) {
          // Playback can advance while the menu is open.
          { queue.playNext(episode = details, current = player.state.value.episode) }
        } else {
          null
        },
      onShare =
        episodeLink?.let { url ->
          { links.share(title = details.episode.title, url = url) }
        },
      onCopyLink = episodeLink?.let { url -> { links.copy(url) } },
      onBack = { backstack.pop() },
      onOpenShow = LocalOpenShow.current?.let { open -> { open(details) } },
      onOpenSettings = LocalOpenSettings.current,
      isQueued = queued == true,
      queueEnabled = queued != null,
      isSaved = saved == true,
      saveEnabled = saved != null,
    )
  }

  /** Resolve before the click so both actions retain the browser's user activation. */
  @Composable
  private fun episodeLink(): String? {
    val episode = details.episode
    episode.link?.let {
      return it
    }
    // An enclosure URL can stand in for a missing RSS GUID. Never match by media URL.
    if (episode.id == episode.enclosure.url || episode.id.isBlank()) return null
    return key(details.episodeKey) {
      remember(catalog, details.podcastTitle) {
          catalog.episodeLink(
            feedUrl = details.feedUrl,
            podcastTitle = details.podcastTitle,
            guid = episode.id,
          )
        }
        .collectAsState()
        .value
    }
  }

  /** Ignore playback ticks and only enable moves that change the queue. */
  @Composable
  private fun canPlayNext(entries: State<List<EpisodeSnapshot>?>): Boolean {
    val selected =
      remember(player) { player.state.mapStateFlow { it.episode?.episodeKey } }.collectAsState()
    return remember(entries, selected, details.episodeKey) {
        derivedStateOf(structuralEqualityPolicy()) {
          val episodes = entries.value ?: return@derivedStateOf false
          val current = selected.value ?: return@derivedStateOf episodes.isEmpty()
          val index = episodes.indexOfFirst { it.episodeKey == current }
          // Playback wraps to the first row when the last episode ends.
          val next = episodes.getOrNull(index + 1) ?: episodes.firstOrNull()
          index >= 0 && current != details.episodeKey && next?.episodeKey != details.episodeKey
        }
      }
      .value
  }

  /** Null disables the action until the repository loads. Ignore changes to other episodes. */
  @Composable
  private fun State<List<EpisodeSnapshot>?>.membership(): Boolean? {
    return remember(this, details.episodeKey) {
        derivedStateOf(structuralEqualityPolicy()) {
          value?.any { it.episodeKey == details.episodeKey }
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
    val onPlayNext: (() -> Unit)?,
    val onBack: () -> Unit,
    val isQueued: Boolean = false,
    val queueEnabled: Boolean = true,
    val isSaved: Boolean = false,
    val saveEnabled: Boolean = true,
    val onShare: (() -> Boolean)? = null,
    val onCopyLink: (suspend () -> CopyResult)? = null,
    val onOpenShow: (() -> Unit)? = null,
    val onOpenSettings: (() -> Unit)? = null,
  ) : BaseModel
}
