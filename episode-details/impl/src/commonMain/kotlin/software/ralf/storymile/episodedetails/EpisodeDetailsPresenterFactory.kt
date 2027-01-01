package software.ralf.storymile.episodedetails

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import software.ralf.storymile.discovery.PodcastDiscoveryRepository
import software.ralf.storymile.downloads.DownloadGate
import software.ralf.storymile.downloads.DownloadRepository
import software.ralf.storymile.player.Player
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.QueueRepository
import software.ralf.storymile.podcast.SavedEpisodeRepository
import software.ralf.storymile.user.UserScope

@Inject
@ContributesBinding(UserScope::class)
class EpisodeDetailsPresenterFactory(
  private val player: Player,
  private val downloads: DownloadRepository,
  private val downloadGate: DownloadGate,
  private val queue: QueueRepository,
  private val savedEpisodes: SavedEpisodeRepository,
  private val links: EpisodeLinkActions,
  private val catalog: PodcastDiscoveryRepository,
) : EpisodeDetailsPresenter.Factory {
  override fun create(details: EpisodeSnapshot): EpisodeDetailsPresenter<*> =
    EpisodeDetailsPresenterImpl(
      details = details,
      player = player,
      downloads = downloads,
      downloadGate = downloadGate,
      queue = queue,
      savedEpisodes = savedEpisodes,
      links = links,
      catalog = catalog,
    )
}
