package software.ralf.storymile.podcastshows

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withCompositionLocal
import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.backstack.nav3.LocalBackstackScope
import software.ralf.app.platform.presenter.backstack.nav3.requireNotNull
import software.ralf.app.platform.presenter.compose.ComposePresenter
import software.ralf.storymile.episodedetails.EpisodeDetailsPresenter
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.PodcastEpisode
import software.ralf.storymile.podcast.PodcastFeed
import software.ralf.storymile.user.LocalOpenSettings

/**
 * Keeps a show's episode order and selection in one backstack entry, even if the feed refreshes.
 */
class ShowEpisodePagerPresenter(
  private val feed: PodcastFeed,
  private val initialEpisode: EpisodeSnapshot,
  private val episodeDetailsFactory: EpisodeDetailsPresenter.Factory,
) : ComposePresenter<Unit, ShowEpisodePagerPresenter.Model> {
  @Composable
  override fun present(input: Unit): Model {
    val backstack = LocalBackstackScope.requireNotNull()
    var selected by remember {
      val index = feed.episodes.indexOfFirst { it.id == initialEpisode.episode.id }
      require(index >= 0) { "The selected episode must belong to the show." }
      mutableIntStateOf(index)
    }
    var paging by remember { mutableStateOf(false) }

    // Prepare the neighbors for a drag without observing downloads for the entire feed.
    val radius = if (paging) 1 else 0
    val first = (selected - radius).coerceAtLeast(0)
    val last = (selected + radius).coerceAtMost(feed.episodes.lastIndex)
    val pages =
      (first..last).associateWith { index ->
        val episode = feed.episodes[index]
        key(episode.id) {
          val presenter = remember {
            // A redirect can change the feed URL. Keep the identity used by the show rows.
            episodeDetailsFactory.create(
              details = feed.snapshot(episode = episode, feedUrl = initialEpisode.feedUrl),
            )
          }
          // Every page belongs to the same show. Its title returns to the existing list.
          withCompositionLocal(LocalOpenShow provides { backstack.pop() }) {
            presenter.present(Unit)
          }
        }
      }
    return Model(
      episodes = feed.episodes,
      selectedPage = selected,
      pages = pages,
      onSelectPage = { selected = it },
      onPagingChange = { paging = it },
      onBack = { backstack.pop() },
      onOpenSettings = LocalOpenSettings.current,
    )
  }

  /** [pages] contains the selected episode and its available neighbors while paging. */
  data class Model(
    val episodes: List<PodcastEpisode>,
    val selectedPage: Int,
    val pages: Map<Int, BaseModel>,
    val onSelectPage: (Int) -> Unit,
    val onPagingChange: (Boolean) -> Unit,
    val onBack: () -> Unit,
    val onOpenSettings: (() -> Unit)?,
  ) : BaseModel
}
