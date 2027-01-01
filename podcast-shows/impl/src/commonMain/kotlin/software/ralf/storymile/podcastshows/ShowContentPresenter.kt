package software.ralf.storymile.podcastshows

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.backstack.nav3.LocalBackstackScope
import software.ralf.app.platform.presenter.backstack.nav3.backstack
import software.ralf.app.platform.presenter.backstack.nav3.requireNotNull
import software.ralf.app.platform.presenter.compose.ComposePresenter
import software.ralf.storymile.discovery.PodcastDiscoveryRepository
import software.ralf.storymile.discovery.PodcastDiscoveryRepository.State as CatalogState
import software.ralf.storymile.episodedetails.EpisodeDetailsPresenter
import software.ralf.storymile.episodedetails.LocalEpisodeListPlayback
import software.ralf.storymile.player.Player
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.PodcastFeed
import software.ralf.storymile.podcast.PodcastFeedRepository
import software.ralf.storymile.podcast.PodcastFeedRepository.State as FeedState
import software.ralf.storymile.podcast.SavedShowRepository
import software.ralf.storymile.user.LocalOpenSettings
import software.ralf.storymile.util.HtmlDescription

class ShowContentPresenter(
  private val catalog: PodcastDiscoveryRepository,
  private val feeds: PodcastFeedRepository,
  private val episodeDetailsFactory: EpisodeDetailsPresenter.Factory,
  private val player: Player,
  private val savedShows: SavedShowRepository,
  private val selection: ShowSelection,
  private val source: ShowSource,
  private val onBack: () -> Unit,
) : ComposePresenter<Unit, ShowContentPresenter.Model> {
  @Composable
  override fun present(input: Unit): Model {
    val backstack = LocalBackstackScope.requireNotNull()
    val saved by savedShows.shows.collectAsState()
    val openEpisode: (PodcastFeed, EpisodeSnapshot) -> Unit = { feed, episode ->
      val presenter =
        ShowEpisodePagerPresenter(
          feed = feed,
          initialEpisode = episode,
          episodeDetailsFactory = episodeDetailsFactory,
        )
      if (backstack.backstack.size > 1) {
        backstack.replaceTop(presenter)
      } else {
        backstack.push(presenter)
      }
    }
    return when (selection) {
      is ShowSelection.Discovery ->
        presentDiscoveryShow(selection = selection, saved = saved, openEpisode = openEpisode)
      is ShowSelection.Saved -> {
        var selected by remember { mutableStateOf(selection.initialShow) }
        presentFeedShow(
          feedUrl = selected.feedUrl,
          title = selected.title,
          saved = saved,
          openEpisode = openEpisode,
          initialShow = selected,
          pane = ShowListPane.Saved(shows = saved.orEmpty(), onSelect = { selected = it }),
        )
      }
      is ShowSelection.Feed ->
        presentFeedShow(
          feedUrl = selection.feedUrl,
          title = selection.title,
          saved = saved,
          openEpisode = openEpisode,
        )
    }
  }

  @Composable
  private fun presentDiscoveryShow(
    selection: ShowSelection.Discovery,
    saved: List<PodcastFeed>?,
    openEpisode: (PodcastFeed, EpisodeSnapshot) -> Unit,
  ): Model {
    var podcast by remember { mutableStateOf(selection.initialPodcast) }
    val lookup =
      key(podcast.id) {
        val state by remember { catalog.lookup(podcast.id) }.collectAsState()
        state
      }
    val selected =
      (lookup as? CatalogState.Success)?.podcasts?.firstOrNull { it.id == podcast.id } ?: podcast
    val feedUrl = (selected.feedUrl ?: podcast.feedUrl)?.trim()?.takeIf { it.isNotEmpty() }
    val feedState =
      key(feedUrl) {
        feedUrl?.let { url ->
          val state by remember { feeds.feed(url) }.collectAsState()
          state
        }
      }
    val feed = (feedState as? FeedState.Success)?.feed
    val episodes =
      EpisodesModel(
        playback = LocalEpisodeListPlayback.current,
        episodes =
          remember(feed, feedUrl, openEpisode) {
            feed
              ?.episodeRows(
                feedUrl = requireNotNull(feedUrl),
                onPlay = { player.play(it) },
                onSelect = { openEpisode(feed, it) },
              )
              .orEmpty()
          },
        loading =
          if (feedUrl == null) lookup == CatalogState.Loading else feedState == FeedState.Loading,
        failed =
          if (feedUrl == null) lookup == CatalogState.Error else feedState == FeedState.Error,
        onRetry = {
          if (feedState == FeedState.Error) {
            feeds.refresh(requireNotNull(feedUrl))
          } else if (feedUrl == null && lookup == CatalogState.Error) {
            catalog.refresh(podcast.id)
          }
        },
      )
    return showModel(
      podcast =
        ShowPreview(
          id = selected.id,
          title = selected.title,
          author = selected.author,
          artworkUrl = selected.artworkUrl,
          description = selected.description,
        ),
      episodes = episodes,
      followed = saved != null && saved.any { it.feedUrl == feedUrl },
      canToggleFollow = saved != null,
      feedUrl = feedUrl,
      feedToSave = feed,
      pane =
        ShowListPane.Discovery(
          podcasts = selection.podcasts,
          onSelect = { podcast = it },
        ),
    )
  }

  @Composable
  private fun presentFeedShow(
    feedUrl: String,
    title: String,
    saved: List<PodcastFeed>?,
    openEpisode: (PodcastFeed, EpisodeSnapshot) -> Unit,
    initialShow: PodcastFeed? = null,
    pane: ShowListPane? = null,
  ): Model {
    val stored = saved?.firstOrNull { it.feedUrl == feedUrl }
    val snapshot = stored ?: initialShow
    val latest by
      key(feedUrl) {
        val feed = remember { feeds.feed(feedUrl) }
        // Use a cached response immediately. Keep the last successful feed during refreshes.
        @Suppress("StateFlowValueCalledInComposition")
        val initialFeed = remember(feed) { feed.value }
        produceState(initialFeed) {
          feed.collect { state ->
            if (state is FeedState.Success || value !is FeedState.Success) {
              value = state
            }
          }
        }
      }
    val show =
      (latest as? FeedState.Success)?.feed?.let {
        it.copy(
          // Redirects must not change the identity used by Follow and episode actions.
          feedUrl = feedUrl,
          description = it.description ?: snapshot?.description,
          author = it.author ?: snapshot?.author,
          artworkUrl = it.artworkUrl ?: snapshot?.artworkUrl,
        )
      } ?: snapshot
    return showModel(
      podcast =
        ShowPreview(
          id = feedUrl,
          title = show?.title ?: title,
          author = show?.author,
          artworkUrl = show?.artworkUrl,
          description =
            remember(show?.description) { HtmlDescription.plainText(show?.description) },
        ),
      episodes =
        EpisodesModel(
          playback = LocalEpisodeListPlayback.current,
          episodes =
            remember(show, openEpisode) {
              show
                ?.episodeRows(
                  onPlay = { player.play(it) },
                  onSelect = { openEpisode(show, it) },
                )
                .orEmpty()
            },
          loading = show == null && latest == FeedState.Loading,
          failed = show == null && latest == FeedState.Error,
          onRetry = { feeds.refresh(feedUrl) },
        ),
      followed = stored != null,
      canToggleFollow = saved != null,
      feedUrl = feedUrl,
      feedToSave = show,
      pane = pane,
    )
  }

  @Composable
  private fun showModel(
    podcast: ShowPreview,
    episodes: EpisodesModel,
    followed: Boolean,
    canToggleFollow: Boolean,
    feedUrl: String?,
    feedToSave: PodcastFeed?,
    pane: ShowListPane?,
  ): Model {
    var descriptionExpanded by remember(podcast.id) { mutableStateOf(false) }
    val followEnabled = canToggleFollow && (followed || feedToSave != null)
    return Model(
      podcast = podcast,
      feedUrl = feedUrl,
      pane = pane,
      source = source,
      episodes = episodes,
      descriptionExpanded = descriptionExpanded,
      followed = followed,
      followEnabled = followEnabled,
      onToggleFollow = {
        if (followEnabled) {
          val url = requireNotNull(feedUrl)
          if (followed) {
            savedShows.remove(url)
          } else {
            savedShows.save(requireNotNull(feedToSave).copy(feedUrl = url))
          }
        }
      },
      onToggleDescription = { descriptionExpanded = !descriptionExpanded },
      onBack = onBack,
      onOpenSettings = LocalOpenSettings.current,
    )
  }

  data class Model(
    val podcast: ShowPreview,
    /** Null when the user opened a show directly from an episode. */
    val pane: ShowListPane?,
    val source: ShowSource,
    val episodes: EpisodesModel,
    val descriptionExpanded: Boolean,
    val followed: Boolean,
    val followEnabled: Boolean,
    val onToggleFollow: () -> Unit,
    val onToggleDescription: () -> Unit,
    val onBack: () -> Unit,
    val onOpenSettings: (() -> Unit)? = null,
    val feedUrl: String? = null,
  ) : BaseModel
}
