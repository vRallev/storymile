package software.ralf.storymile.libraryhistory

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.backstack.nav3.backstack
import software.ralf.app.platform.presenter.backstack.nav3.presenterBackstack
import software.ralf.app.platform.presenter.compose.ComposePresenter
import software.ralf.storymile.downloads.DownloadRepository
import software.ralf.storymile.downloads.downloadedEpisodeKeys
import software.ralf.storymile.episodedetails.EpisodeDetailsPresenter
import software.ralf.storymile.episodedetails.LocalEpisodeListPlayback
import software.ralf.storymile.player.EpisodeListPlayback
import software.ralf.storymile.podcast.EpisodeHistoryRepository
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.podcast.LocalEpisodeId
import software.ralf.storymile.podcast.PlayedEpisode
import software.ralf.storymile.user.UserScope

/** Opens stored episode details from the current profile's listening history. */
@Inject
@ContributesBinding(UserScope::class)
class LibraryHistoryPresenterImpl(
  private val history: EpisodeHistoryRepository,
  private val episodeDetailsFactory: EpisodeDetailsPresenter.Factory,
  private val downloads: DownloadRepository,
) : LibraryHistoryPresenter {
  @Composable
  override fun present(input: Unit): Model {
    val rows = history.episodes.collectAsState().value
    val downloadedEpisodeKeys = remember(downloads) { downloads.downloadedEpisodeKeys() }
    val listRoot = remember { ComposePresenter<Unit, Selection> { Selection(null) } }
    return presenterBackstack(listRoot) { models ->
      val selectedId = (models.last() as Selection).episodeId
      val selected = selectedId?.let { id -> rows?.firstOrNull { it.episodeId == id } }
      if (selectedId != null && rows != null && selected == null) {
        // The user removed the open episode. Drop its navigation entry after recomposition.
        val removed = backstack.last()
        LaunchedEffect(removed) {
          if (backstack.last() === removed) {
            pop()
          }
        }
      }
      val preview = selected ?: rows?.firstOrNull()
      val details = preview?.let { row ->
        key(row.episodeId) {
          val episode = row.snapshot
          val presenter = remember(episode) { episodeDetailsFactory.create(episode) }
          presenter.present(Unit)
        }
      }
      Model(
        isEmpty = rows?.isEmpty() == true,
        list =
          ListModel(
            episodes = rows,
            playback = LocalEpisodeListPlayback.current,
            downloadedEpisodes = downloadedEpisodeKeys.collectAsState().value,
            preview = details,
            previewId = preview?.episodeId,
            onSelect = { episodeId ->
              val destination = ComposePresenter<Unit, Selection> { Selection(episodeId) }
              if (backstack.size == 1) {
                push(destination)
              } else {
                replaceTop(destination)
              }
            },
            onRemove = { episodeId -> history.remove(episodeId) },
          ),
        openedEpisode = details.takeIf { selected != null },
        onCloseEpisode = { pop() },
      )
    }
  }

  /** Stores only the local ID in navigation so the detail pane follows metadata changes. */
  private data class Selection(val episodeId: LocalEpisodeId?) : BaseModel

  /**
   * Renderer state includes the details to preview in a wide layout. Null episodes mean loading.
   */
  data class ListModel(
    val episodes: List<PlayedEpisode>?,
    val downloadedEpisodes: Set<EpisodeKey>,
    val preview: BaseModel?,
    val previewId: LocalEpisodeId?,
    val onSelect: (LocalEpisodeId) -> Unit,
    val onRemove: (LocalEpisodeId) -> Unit,
    val playback: EpisodeListPlayback? = null,
  ) : BaseModel

  /** The list exposes its rows and selection to the renderer. */
  data class Model(
    override val isEmpty: Boolean,
    override val list: ListModel,
    override val openedEpisode: BaseModel?,
    override val onCloseEpisode: () -> Unit,
  ) : LibraryHistoryPresenter.Model
}
