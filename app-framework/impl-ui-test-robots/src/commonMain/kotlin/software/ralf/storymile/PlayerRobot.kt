package software.ralf.storymile

import assertk.assertThat
import assertk.assertions.isEqualTo
import kotlin.time.Duration.Companion.seconds
import software.ralf.app.platform.inject.robot.ContributesRobot
import software.ralf.app.platform.robot.Robot
import software.ralf.storymile.player.Player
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

  /** Plays the first bundled episode so tests can pair it with a saved download. */
  fun playFirstSample() {
    player.play(FakePodcasts.queue.first())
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
