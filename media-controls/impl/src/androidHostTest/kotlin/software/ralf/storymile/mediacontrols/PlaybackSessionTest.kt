package software.ralf.storymile.mediacontrols

import assertk.assertThat
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import kotlin.test.Test
import software.ralf.storymile.player.Player
import software.ralf.storymile.player.testing.PreviewTestPlayer
import software.ralf.storymile.podcast.LocalEpisodeId

class PlaybackSessionTest {
  private val episodes = PreviewTestPlayer().apply { showPreview() }.state.value.queuedEpisodes
  private val selected =
    Player.State(episode = episodes.first(), localEpisodeId = LocalEpisodeId(1))
  private val start = selected.copy(playWhenReady = true)
  private val next = Player.State(episode = episodes[1], localEpisodeId = LocalEpisodeId(2))

  @Test
  fun `only play opens the card and an immediate pause keeps it visible`() {
    assertThat(selected.requestsPlayback).isFalse()
    assertThat(start.requestsPlayback).isTrue()

    val session = PlaybackSession(start)
    assertThat(session.accepts(selected)).isTrue()
    val pausedSeek = selected.copy(requestedSeekPositionMillis = 30_000)
    assertThat(session.accepts(pausedSeek)).isTrue()
    // Dismissing the card while paused must not let a seek open another one.
    assertThat(pausedSeek.requestsPlayback).isFalse()
  }

  @Test
  fun `autoplay keeps one session but pause at end does not announce an unplayed episode`() {
    val autoplay = PlaybackSession(start)
    assertThat(autoplay.accepts(next.copy(playWhenReady = true))).isTrue()
    assertThat(autoplay.accepts(next)).isTrue()
    assertThat(PlaybackSession(start).accepts(next)).isFalse()
    assertThat(next.requestsPlayback).isFalse()
  }

  @Test
  fun `a feed refresh keeps the paused episode by local ID`() {
    val updated = selected.copy(episode = episodes[1])
    assertThat(PlaybackSession(start).accepts(updated)).isTrue()
  }

  @Test
  fun `completion removal and failure retire the card until another play request`() {
    val finished = start.copy(isComplete = true)
    val failed = start.copy(error = "Offline")
    for (end in listOf(finished, failed, Player.State())) {
      assertThat(PlaybackSession(start).accepts(end)).isFalse()
      assertThat(end.requestsPlayback).isFalse()
    }
  }
}
