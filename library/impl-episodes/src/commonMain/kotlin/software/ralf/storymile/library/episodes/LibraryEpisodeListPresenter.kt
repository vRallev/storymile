package software.ralf.storymile.library.episodes

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import kotlinx.coroutines.flow.StateFlow
import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.backstack.nav3.LocalBackstackScope
import software.ralf.app.platform.presenter.backstack.nav3.backstack
import software.ralf.app.platform.presenter.backstack.nav3.presenterBackstack
import software.ralf.app.platform.presenter.backstack.nav3.requireNotNull
import software.ralf.app.platform.presenter.compose.ComposePresenter
import software.ralf.storymile.episodedetails.EpisodeDetailsPresenter
import software.ralf.storymile.library.LibraryEpisodesPresenter
import software.ralf.storymile.library.LibraryEpisodesPresenter.Model
import software.ralf.storymile.library.LibraryRemovalUndo
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.podcast.EpisodeSnapshot

/** Each tab owns its backstack, preview and pending Undo. Only Queue supplies a reorder action. */
sealed class LibraryEpisodeListPresenter(
  private val episodes: StateFlow<List<EpisodeSnapshot>?>,
  private val episodeDetailsFactory: EpisodeDetailsPresenter.Factory,
  private val removeWithUndo: (EpisodeSnapshot, (undo: () -> Unit) -> Unit) -> Unit,
  private val onReorder: ((episode: EpisodeSnapshot, target: EpisodeSnapshot) -> Unit)?,
) : LibraryEpisodesPresenter {
  @Composable
  override fun present(input: Unit): Model<ListModel> {
    val removals = remember { LibraryRemovalUndo() }
    val removal by removals.pending.collectAsState()
    val listPresenter = remember { ComposePresenter<Unit, ListModel> { presentList(removals) } }
    return presenterBackstack(listPresenter) { models ->
      val list = models.first() as ListModel
      val opened = models.last() as? DetailsModel
      val removed =
        opened != null && list.episodes?.none { it.episodeKey == opened.episodeKey } == true
      // Loading keeps the open destination. Only a loaded list can confirm a removal.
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
    val entries by episodes.collectAsState()
    return ListModel(
      episodes = entries,
      onReorder = onReorder,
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
        removeWithUndo(episode, removals::offer)
      },
    )
  }

  /** The selected identity stays available even when details expose only an opaque model. */
  data class DetailsModel(val episodeKey: EpisodeKey, val content: BaseModel) : BaseModel

  /** Renderer state supplies the list and the episode to preview beside it. */
  data class ListModel(
    val episodes: List<EpisodeSnapshot>?,
    val onSelect: (EpisodeSnapshot) -> Unit,
    val onReorder: ((episode: EpisodeSnapshot, target: EpisodeSnapshot) -> Unit)?,
    val onRemove: (EpisodeSnapshot) -> Unit,
    val selection: DetailsModel? = null,
  ) : BaseModel
}
