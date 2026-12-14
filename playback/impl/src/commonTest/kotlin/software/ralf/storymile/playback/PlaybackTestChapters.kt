package software.ralf.storymile.playback

import kotlinx.coroutines.flow.MutableStateFlow
import software.ralf.storymile.podcast.EpisodeChapter
import software.ralf.storymile.podcast.EpisodeChapterRepository
import software.ralf.storymile.podcast.EpisodeSnapshot

/** Starts with inline chapters and lets tests deliver updates after playback begins. */
internal class PlaybackTestChapters : EpisodeChapterRepository {
  private val entries = mutableMapOf<EpisodeSnapshot, MutableStateFlow<List<EpisodeChapter>>>()

  override fun chapters(episode: EpisodeSnapshot) =
    entries.getOrPut(episode) { MutableStateFlow(episode.episode.chapters) }
}
