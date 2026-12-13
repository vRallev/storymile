package software.ralf.storymile.episodedetails

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import software.ralf.storymile.player.Player
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.QueueRepository
import software.ralf.storymile.podcast.SavedEpisodeRepository
import software.ralf.storymile.user.UserScope

@Inject
@ContributesBinding(UserScope::class)
class EpisodeDetailsPresenterFactory(
  private val player: Player,
  private val queue: QueueRepository,
  private val savedEpisodes: SavedEpisodeRepository,
) : EpisodeDetailsPresenter.Factory {
  override fun create(details: EpisodeSnapshot): EpisodeDetailsPresenter<*> =
    EpisodeDetailsPresenterImpl(
      details = details,
      player = player,
      queue = queue,
      savedEpisodes = savedEpisodes,
    )
}
