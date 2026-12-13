package software.ralf.storymile.playback

import kotlinx.coroutines.flow.MutableStateFlow
import software.ralf.storymile.podcast.EpisodeChapter
import software.ralf.storymile.podcast.EpisodeChapterRepository
import software.ralf.storymile.podcast.QueuedEpisode

/** Starts with inline chapters and lets tests deliver updates after playback begins. */
internal class PlaybackTestChapters : EpisodeChapterRepository {
  private val entries = mutableMapOf<QueuedEpisode, MutableStateFlow<List<EpisodeChapter>>>()

  override fun chapters(episode: QueuedEpisode) =
    entries.getOrPut(episode) { MutableStateFlow(episode.episode.chapters) }
}
