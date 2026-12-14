package software.ralf.storymile.podcast

import kotlinx.coroutines.flow.StateFlow

/** Shares chapter navigation for the selected episode in this profile. */
interface EpisodeChapterRepository {
  /**
   * Selects [episode] and returns its visible chapters in playback order. Inline chapters take
   * precedence over a linked chapter file, which refreshes from the publisher during collection. If
   * neither source is present, use a timestamped outline in the episode description. An empty list
   * means no chapters are available yet.
   *
   * Changing the selection or stopping collection cancels the previous load.
   */
  fun chapters(episode: EpisodeSnapshot): StateFlow<List<EpisodeChapter>>
}
