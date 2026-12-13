package software.ralf.storymile.libraryhistory

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import kotlin.time.Instant
import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.backstack.nav3.backstack
import software.ralf.app.platform.presenter.backstack.nav3.presenterBackstack
import software.ralf.app.platform.presenter.compose.ComposePresenter
import software.ralf.storymile.episodedetails.EpisodeDetails
import software.ralf.storymile.episodedetails.EpisodeDetailsPresenter
import software.ralf.storymile.podcast.EpisodeHistoryRepository
import software.ralf.storymile.podcast.LocalEpisodeId
import software.ralf.storymile.user.UserScope

/** Opens stored episode details from the current profile's listening history. */
@Inject
@ContributesBinding(UserScope::class)
class LibraryHistoryPresenterImpl(
  private val history: EpisodeHistoryRepository,
  private val episodeDetailsFactory: EpisodeDetailsPresenter.Factory,
) : LibraryHistoryPresenter {
  @Composable
  override fun present(input: Unit): Model {
    val historyEpisodes by history.episodes.collectAsState()
    val rows =
      remember(historyEpisodes) {
        historyEpisodes?.map { entry ->
          Row(
            episodeId = entry.episodeId,
            lastPlayedAt = entry.lastPlayedAt,
            details =
              EpisodeDetails(
                feedUrl = entry.snapshot.feedUrl,
                podcastTitle = entry.snapshot.podcastTitle,
                artworkUrl = entry.snapshot.artworkUrl,
                episode = entry.snapshot.episode,
              ),
          )
        }
      }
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
          val presenter = remember(row.details) { episodeDetailsFactory.create(row.details) }
          presenter.present(Unit)
        }
      }
      Model(
        isEmpty = rows?.isEmpty() == true,
        list =
          ListModel(
            episodes = rows,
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

  /** One row of listening history with its most recent play and episode detail snapshot. */
  data class Row(
    val episodeId: LocalEpisodeId,
    val lastPlayedAt: Instant,
    val details: EpisodeDetails,
  )

  /**
   * Renderer state includes the details to preview in a wide layout. Null episodes mean loading.
   */
  data class ListModel(
    val episodes: List<Row>?,
    val preview: BaseModel?,
    val previewId: LocalEpisodeId?,
    val onSelect: (LocalEpisodeId) -> Unit,
    val onRemove: (LocalEpisodeId) -> Unit,
  ) : BaseModel

  /** The list exposes its rows and selection to the renderer. */
  data class Model(
    override val isEmpty: Boolean,
    override val list: ListModel,
    override val openedEpisode: BaseModel?,
    override val onCloseEpisode: () -> Unit,
  ) : LibraryHistoryPresenter.Model
}
