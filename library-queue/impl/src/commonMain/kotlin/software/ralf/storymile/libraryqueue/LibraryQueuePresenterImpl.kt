package software.ralf.storymile.libraryqueue

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.backstack.nav3.LocalBackstackScope
import software.ralf.app.platform.presenter.backstack.nav3.backstack
import software.ralf.app.platform.presenter.backstack.nav3.presenterBackstack
import software.ralf.app.platform.presenter.backstack.nav3.requireNotNull
import software.ralf.app.platform.presenter.compose.ComposePresenter
import software.ralf.storymile.downloads.DownloadRepository
import software.ralf.storymile.downloads.downloadedEpisodeKeys
import software.ralf.storymile.episodedetails.EpisodeDetailsPresenter
import software.ralf.storymile.episodedetails.LocalEpisodeListPlayback
import software.ralf.storymile.library.LibraryRemovalUndo
import software.ralf.storymile.player.EpisodeListPlayback
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.QueueRepository
import software.ralf.storymile.user.UserScope

@Inject
@ContributesBinding(UserScope::class)
class LibraryQueuePresenterImpl(
  private val queue: QueueRepository,
  private val episodeDetailsFactory: EpisodeDetailsPresenter.Factory,
  private val downloads: DownloadRepository,
) : LibraryQueuePresenter {
  @Composable
  override fun present(input: Unit): Model {
    val removals = remember { LibraryRemovalUndo() }
    val removal by removals.pending.collectAsState()
    val listPresenter = remember {
      ComposePresenter<Unit, ListModel> {
        val backstack = LocalBackstackScope.requireNotNull()
        val episodes by queue.episodes.collectAsState()
        val downloadedEpisodeKeys = remember(downloads) { downloads.downloadedEpisodeKeys() }
        ListModel(
          episodes = episodes,
          playback = LocalEpisodeListPlayback.current,
          downloadedEpisodes = downloadedEpisodeKeys.collectAsState().value,
          onSelect = { episode ->
            val details = episodeDetailsFactory.create(episode)
            val destination =
              ComposePresenter<Unit, DetailsModel> {
                DetailsModel(episodeKey = episode.episodeKey, content = details.present(Unit))
              }
            if (backstack.backstack.size == 1) {
              backstack.push(destination)
            } else {
              backstack.replaceTop(destination)
            }
          },
          onReorder = { episode, target ->
            queue.move(episode = episode, target = target)
          },
          onRemove = { episode ->
            queue.removeWithUndo(episode) { undo ->
              removals.offer(undo)
            }
          },
        )
      }
    }
    return presenterBackstack(listPresenter) { models ->
      val list = models.first() as ListModel
      val destination = models.last() as? DetailsModel
      val removed =
        destination != null &&
          list.episodes?.none { it.episodeKey == destination.episodeKey } == true
      LaunchedEffect(destination?.episodeKey, removed) {
        if (removed) pop()
      }
      val opened = destination.takeUnless { removed }
      val details =
        opened
          ?: list.episodes?.firstOrNull()?.let { first ->
            val preview = remember(first) { episodeDetailsFactory.create(first) }
            DetailsModel(episodeKey = first.episodeKey, content = preview.present(Unit))
          }
      Model(
        isEmpty = list.episodes?.isEmpty() == true,
        list = list.copy(selection = details),
        openedEpisode = opened?.content,
        onCloseEpisode = { pop() },
        removal = removal,
      )
    }
  }

  /** Keeps the renderer's queue rows and selection in [list]. */
  data class Model(
    override val isEmpty: Boolean,
    override val list: ListModel,
    override val openedEpisode: BaseModel?,
    override val onCloseEpisode: () -> Unit,
    override val removal: LibraryRemovalUndo.Removal?,
  ) : LibraryQueuePresenter.Model

  /** Renderer-only rows and actions, with the opened episode or first queue entry selected. */
  data class ListModel(
    val episodes: List<EpisodeSnapshot>?,
    val downloadedEpisodes: Set<EpisodeKey>,
    val playback: EpisodeListPlayback?,
    val onSelect: (EpisodeSnapshot) -> Unit,
    val onReorder: (episode: EpisodeSnapshot, target: EpisodeSnapshot) -> Unit,
    val onRemove: (EpisodeSnapshot) -> Unit,
    val selection: DetailsModel? = null,
  ) : BaseModel

  data class DetailsModel(val episodeKey: EpisodeKey, val content: BaseModel) : BaseModel
}
