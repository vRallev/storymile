package software.ralf.storymile.podcastshows

import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.compose.ComposePresenter
import software.ralf.storymile.discovery.DiscoveredPodcast
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.PodcastFeed

/** Presents a selected show and its episode details in the caller's backstack. */
interface ShowPresenter : ComposePresenter<Unit, ShowPresenter.Model> {
  /** Opens a show with the context of its source screen. */
  interface Factory {
    /** Opens [podcast] with [catalog] as the list displayed beside it in wide layouts. */
    fun create(
      podcast: DiscoveredPodcast,
      catalog: List<DiscoveredPodcast>,
      source: ShowSource.Discovery,
    ): ShowPresenter

    /**
     * Opens [show] with stored episodes while the feed loads and followed shows in wide layouts.
     */
    fun create(show: PodcastFeed): ShowPresenter

    /** Opens the feed for [episode], even if the user does not follow the show. */
    fun create(episode: EpisodeSnapshot): ShowPresenter
  }

  /** A tab that can display a show in its own backstack. */
  interface Host : BaseModel {
    /** The active show, including when its episode details cover the list. */
    val currentShow: Model?
  }

  /** Identifies the selected show and lets the caller return to its episode list. */
  interface Model : BaseModel {
    /** The selected feed before redirects. Null while the catalog resolves the feed. */
    val feedUrl: String?

    /** Closes the episode details. Null while the show is the current destination. */
    val onCloseEpisode: (() -> Unit)?

    /** Closes episode details if open. Otherwise returns to the screen that opened the show. */
    val onBack: () -> Unit
  }
}
