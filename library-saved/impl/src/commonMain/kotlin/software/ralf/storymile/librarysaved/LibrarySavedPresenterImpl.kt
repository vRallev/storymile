package software.ralf.storymile.librarysaved

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import software.ralf.storymile.podcast.SavedEpisodeRepository
import software.ralf.storymile.user.UserScope

@Inject
@ContributesBinding(UserScope::class)
class LibrarySavedPresenterImpl(
  private val savedEpisodes: SavedEpisodeRepository,
  private val episodeDetailsFactory: EpisodeDetailsPresenter.Factory,
  private val downloads: DownloadRepository,
) : LibrarySavedPresenter {
  @Composable
  override fun present(input: Unit): Model {
    val removals = remember { LibraryRemovalUndo() }
    val removal by removals.pending.collectAsState()
    val listPresenter = remember { ComposePresenter<Unit, ListModel> { presentList(removals) } }
    return presenterBackstack(listPresenter) { models ->
      val list = models.first() as ListModel
      val opened = models.last() as? DetailsModel
      val removed =
        opened != null && list.episodes?.none { it.episodeKey == opened.episodeKey } == true
      if (removed) {
        val destination = backstack.last()
        LaunchedEffect(destination) {
          if (backstack.last() === destination) {
            pop()
          }
        }
      }
      val selection = opened.takeUnless { removed }
      val details =
        selection
          ?: list.episodes?.firstOrNull()?.let { first ->
            key(first.episodeKey) {
              val preview = remember(first) { episodeDetailsFactory.create(first) }
              DetailsModel(episodeKey = first.episodeKey, content = preview.present(Unit))
            }
          }
      Model(
        isEmpty = list.episodes?.isEmpty() == true,
        list = list.copy(selection = details),
        openedEpisode = selection?.content,
        onCloseEpisode = { pop() },
        removal = removal,
      )
    }
  }

  @Composable
  private fun presentList(removals: LibraryRemovalUndo): ListModel {
    val backstack = LocalBackstackScope.requireNotNull()
    val episodes by savedEpisodes.episodes.collectAsState()
    val downloadedEpisodeKeys = remember(downloads) { downloads.downloadedEpisodeKeys() }
    return ListModel(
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
      onRemove = { episode ->
        savedEpisodes.removeWithUndo(episode) { undo -> removals.offer(undo) }
      },
    )
  }

  data class DetailsModel(val episodeKey: EpisodeKey, val content: BaseModel) : BaseModel

  /** Renderer state supplies the list and the episode to preview beside it. */
  data class ListModel(
    val episodes: List<EpisodeSnapshot>?,
    val downloadedEpisodes: Set<EpisodeKey>,
    val onSelect: (EpisodeSnapshot) -> Unit,
    val onRemove: (EpisodeSnapshot) -> Unit,
    val selection: DetailsModel? = null,
    val playback: EpisodeListPlayback? = null,
  ) : BaseModel

  data class Model(
    override val isEmpty: Boolean,
    override val list: BaseModel,
    override val openedEpisode: BaseModel?,
    override val onCloseEpisode: () -> Unit,
    override val removal: LibraryRemovalUndo.Removal?,
  ) : LibrarySavedPresenter.Model
}
