package software.ralf.storymile.player.testing

import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import software.ralf.storymile.player.PlaybackPreferences
import software.ralf.storymile.player.Player
import software.ralf.storymile.podcast.EpisodeChapter
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.PodcastEnclosure
import software.ralf.storymile.podcast.PodcastEpisode

/** Provides a controllable playback preview for presenter and layout tests. */
open class PreviewTestPlayer(
  private val playbackPreferences: PlaybackPreferences = FakePlaybackPreferences(),
  coroutineScope: CoroutineScope? = null,
) : FakePlayer() {
  @Volatile private var simulatePlayback = false

  init {
    coroutineScope?.launch {
      playbackPreferences.state.collect { refreshPreferences() }
    }
  }

  /** Starts the preview at 12:34 with [chapters] and [artworkUrl] on the playing episode. */
  fun showPreview(chapters: List<EpisodeChapter> = emptyList(), artworkUrl: String? = null) {
    simulatePlayback = true
    val episodes =
      listOf(
        episode(
          title = "The art of slowing down",
          durationSeconds = 2538,
          chapters = chapters,
          artworkUrl = artworkUrl,
        ),
        episode(title = "The sound of a quieter life", durationSeconds = 2220),
        episode(title = "Making room for what matters", durationSeconds = 2880),
        episode(title = "Small moments, big meaning", durationSeconds = 2340),
      )
    playbackPreferences.setShowSpeed(feedUrl = episodes.first().feedUrl, speed = 1.2f)
    publish(
      Player.State(
          title = episodes.first().episode.title,
          episode = episodes.first(),
          queuedEpisodes = episodes,
          positionMillis = 754_000,
          durationMillis = 2_538_000,
          isPlaying = true,
          isReady = true,
        )
        .withPreferences(playbackPreferences.state.value),
    )
  }

  fun hidePreview() {
    simulatePlayback = false
    publish(Player.State())
  }

  fun publishAudio(snapshot: Player.State) {
    simulatePlayback = false
    val selected = state.value.episode
    val title = snapshot.title ?: selected?.episode?.title
    publish(
      snapshot.copy(
        episode =
          snapshot.episode
            ?: selected?.let { it.copy(episode = it.episode.copy(title = checkNotNull(title))) },
      ),
    )
  }

  override fun togglePlayback() {
    super.togglePlayback()
    updatePreview { it.copy(isPlaying = !it.isPlaying) }
  }

  override fun pause() {
    super.pause()
    updatePreview { it.copy(isPlaying = false, playWhenReady = false) }
  }

  override fun seekTo(positionMillis: Long) {
    super.seekTo(positionMillis)
    updatePreview { it.copy(positionMillis = positionMillis.coerceIn(0, it.durationMillis)) }
  }

  override fun setSpeed(speed: Float) {
    super.setSpeed(speed)
    setShowSpeed(speed)
  }

  override fun useDefaultSpeed() {
    super.useDefaultSpeed()
    setShowSpeed(null)
  }

  private fun setShowSpeed(speed: Float?) {
    val episode = state.value.episode ?: return
    if (simulatePlayback) {
      playbackPreferences.setShowSpeed(feedUrl = episode.feedUrl, speed = speed)
      refreshPreferences()
    }
  }

  private fun refreshPreferences() {
    updatePreview { it.withPreferences(playbackPreferences.state.value) }
  }

  private fun updatePreview(change: (Player.State) -> Player.State) {
    updateState { if (simulatePlayback) change(it) else it }
  }

  override fun play(episode: EpisodeSnapshot) {
    super.play(episode)
    updatePreview { current ->
      current
        .copy(
          title = episode.episode.title,
          episode = episode,
          positionMillis = 0,
          durationMillis = episode.episode.duration?.inWholeMilliseconds ?: 0,
          isPlaying = true,
        )
        .withPreferences(playbackPreferences.state.value)
    }
  }

  private fun episode(
    title: String,
    durationSeconds: Int,
    chapters: List<EpisodeChapter> = emptyList(),
    artworkUrl: String? = null,
  ): EpisodeSnapshot =
    EpisodeSnapshot(
      feedUrl = "https://example.test/quiet-current.xml",
      podcastTitle = "The Quiet Current",
      artworkUrl = artworkUrl,
      episode =
        PodcastEpisode(
          id = title,
          title = title,
          description = "Show notes for $title.",
          author = null,
          artworkUrl = artworkUrl,
          publishedAt = null,
          duration = durationSeconds.seconds,
          chapters = chapters,
          enclosure =
            PodcastEnclosure(
              url = "https://example.test/audio.mp3",
              type = "audio/mpeg",
              length = null,
            ),
        ),
    )
}
