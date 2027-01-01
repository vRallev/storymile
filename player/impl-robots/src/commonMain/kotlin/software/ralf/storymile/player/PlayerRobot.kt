package software.ralf.storymile.player

import assertk.assertThat
import assertk.assertions.isEqualTo
import kotlin.time.Duration.Companion.seconds
import software.ralf.app.platform.inject.robot.ContributesRobot
import software.ralf.app.platform.robot.Robot
import software.ralf.storymile.podcast.EpisodeChapter
import software.ralf.storymile.podcast.FakePodcasts
import software.ralf.storymile.user.UserScope

/** Controls playback snapshots and checks commands in application UI tests. */
@ContributesRobot(UserScope::class)
class PlayerRobot(private val player: TestPlayer) : Robot {
  /** Provides a playback preview for layout tests. */
  fun showPreview() {
    player.showPreview()
  }

  /** Simulates a fixed position in the first sample, without opening an audio device. */
  fun showSampleQueue(vararg titles: String, playing: Boolean) {
    val queue = titles.map { title -> FakePodcasts.queue.single { it.episode.title == title } }
    publish(
      Player.State(
        episode = queue.first(),
        queuedEpisodes = queue,
        positionMillis = 4_000,
        durationMillis = 14_000,
        isPlaying = playing,
        isReady = true,
      ),
    )
  }

  /** Starts at the second chapter. The first two chapters share the episode cover. */
  fun showChapterPreview() {
    player.showPreview(
      artworkUrl = FakePodcasts.queue.single { it.episode.id == "test-episode-1" }.artworkUrl,
      chapters =
        listOf(
          EpisodeChapter(title = "A quiet beginning", start = 0.seconds),
          EpisodeChapter(title = "Finding a slower rhythm", start = 754.seconds),
          EpisodeChapter(
            title = "Making space",
            start = 1690.seconds,
            artworkUrl = FakePodcasts.queue.single { it.episode.id == "test-episode-5" }.artworkUrl,
          ),
        ),
    )
  }

  /** Removes playback from layout tests. */
  fun hidePreview() {
    player.hidePreview()
  }

  /** Makes [state] available to both player layouts. */
  fun publish(state: Player.State) {
    player.publishAudio(state)
  }

  /** Checks all transport commands received since the application started. */
  fun seeCommands(toggles: Int, seeks: List<Long>, speeds: List<Float>) {
    assertThat(player.toggleCount).isEqualTo(toggles)
    assertThat(player.seekRequests).isEqualTo(seeks)
    assertThat(player.speedRequests).isEqualTo(speeds)
  }
}
