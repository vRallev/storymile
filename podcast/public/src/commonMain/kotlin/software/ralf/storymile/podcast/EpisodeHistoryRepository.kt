package software.ralf.storymile.podcast

import kotlinx.coroutines.flow.StateFlow

/** Stores the current profile's listening history. Writes run in submission order. */
interface EpisodeHistoryRepository {
  /** One entry per episode, most recently played first. Null until history loads. */
  val episodes: StateFlow<List<PlayedEpisode>?>

  /** Records a playback start for [episodeId]. Playing the episode again moves it to the top. */
  fun record(episode: EpisodeSnapshot, episodeId: LocalEpisodeId)

  /** Removes [episodeId] from history. Its queue, saved status, and listening progress remain. */
  fun remove(episodeId: LocalEpisodeId)
}
