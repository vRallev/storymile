package software.ralf.storymile.podcast.testing

import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.SavedEpisodeRepository

/** Lists the newest bookmark first. */
class FakeSavedEpisodeRepository(initial: List<EpisodeSnapshot>? = null) :
  FakeEpisodeListRepository(initial), SavedEpisodeRepository {
  override fun save(episode: EpisodeSnapshot) = insert(episode, 0)
}
