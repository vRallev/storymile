package software.ralf.storymile.podcast

import kotlinx.coroutines.flow.StateFlow

/** Shares chapter navigation for the selected episode in this profile. */
interface EpisodeChapterRepository {
  /**
   * Selects [episode] and returns its visible chapters in playback order. Inline chapters take
   * precedence. Otherwise, collection loads cached chapters and refreshes them from the publisher.
   * An empty list means no chapters are available yet.
   *
   * Changing the selection or stopping collection cancels the previous load.
   */
  fun chapters(episode: QueuedEpisode): StateFlow<List<EpisodeChapter>>
}
