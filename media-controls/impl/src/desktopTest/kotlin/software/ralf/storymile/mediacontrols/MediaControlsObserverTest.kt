package software.ralf.storymile.mediacontrols

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import kotlin.test.Test
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.buildTestScope
import software.ralf.app.platform.scope.coroutine.destroyAndWait
import software.ralf.app.platform.scope.runTestWithScope
import software.ralf.storymile.mediacontrols.MediaControls.Command
import software.ralf.storymile.mediacontrols.MediaControls.Metadata
import software.ralf.storymile.player.Player
import software.ralf.storymile.player.testing.FakePlayer
import software.ralf.storymile.player.testing.PreviewTestPlayer

class MediaControlsObserverTest {
  private val player = FakePlayer()
  private val controls = TestControls()
  private val queue =
    PreviewTestPlayer()
      .apply { showPreview(artworkUrl = "https://example.test/art.jpg") }
      .state
      .value
      .queuedEpisodes
  private val paused =
    Player.State(
      episode = queue.first(),
      title = queue.first().episode.title,
      queuedEpisodes = queue,
      positionMillis = 50_000,
    )

  @Test
  fun `progress ticks preserve artwork and a pause updates the exact position`() =
    runTestWithScope { scope ->
      observe(scope)
      val metadata =
        Metadata(
          title = queue.first().episode.title,
          show = queue.first().podcastTitle,
          artworkUrl = queue.first().artworkUrl,
          durationMillis = null,
        )
      assertThat(controls.metadata).isEqualTo(listOf(metadata))
      assertThat(controls.playback).isEqualTo(false to 50_000L)

      val playing = paused.copy(isPlaying = true, playWhenReady = true, durationMillis = 100_000)
      publish(playing)
      publish(playing.copy(positionMillis = 50_100))
      assertThat(controls.playback).isEqualTo(true to 50_000L)
      publish(playing.copy(positionMillis = 51_000))
      assertThat(controls.playback).isEqualTo(true to 51_000L)

      publish(paused.copy(positionMillis = 51_200, durationMillis = 100_000))
      assertThat(controls.playback).isEqualTo(false to 51_200L)
      assertThat(controls.metadata)
        .isEqualTo(listOf(metadata, metadata.copy(durationMillis = 100_000)))
    }

  @Test
  fun `pause cancels buffering without starting audio`() = runTestWithScope { scope ->
    observe(scope)
    publish(paused.copy(playWhenReady = true))
    assertThat(controls.playback).isEqualTo(true to 50_000L)
    checkNotNull(controls.listener)(Command.Pause)
    runCurrent()
    assertThat(player.pauseCount).isEqualTo(1)
    assertThat(player.toggleCount).isEqualTo(0)
  }

  @Test
  fun `media keys use the current episode and skip from a pending seek`() =
    runTestWithScope { scope ->
      observe(scope)
      val send = checkNotNull(controls.listener)
      publish(
        paused.copy(
          episode = queue[1],
          title = queue[1].episode.title,
          requestedSeekPositionMillis = 80_000,
          skipIntervalSeconds = 15,
        ),
      )
      assertThat(controls.playback).isEqualTo(false to 80_000L)
      assertThat(controls.metadata.last().title).isEqualTo(queue[1].episode.title)

      send(Command.Play)
      send(Command.Pause)
      send(Command.Toggle)
      send(Command.SkipBack)
      send(Command.SkipForward)
      send(Command.SeekBy(-2_000))
      send(Command.SeekTo(12_345))
      runCurrent()
      assertThat(player.playRequests).isEqualTo(listOf(queue[1]))
      assertThat(player.pauseCount).isEqualTo(1)
      assertThat(player.toggleCount).isEqualTo(1)
      assertThat(player.seekRequests).isEqualTo(listOf(65_000L, 95_000L, 78_000L, 12_345L))
    }

  @Test
  fun `a late command cannot control a refilled queue or a closed profile`() = runTest {
    val scope = Scope.buildTestScope(this)
    observe(scope)
    val original = checkNotNull(controls.listener)
    publish(Player.State())
    assertThat(controls.listener).isNull()

    publish(paused)
    val replacement = checkNotNull(controls.listener)
    original(Command.Toggle)
    runCurrent()
    assertThat(player.toggleCount).isEqualTo(0)
    replacement(Command.Toggle)
    runCurrent()
    assertThat(player.toggleCount).isEqualTo(1)

    scope.destroyAndWait()
    assertThat(controls.listener).isNull()
    replacement(Command.Toggle)
    runCurrent()
    assertThat(player.toggleCount).isEqualTo(1)
  }

  private fun TestScope.observe(scope: Scope) {
    scope.register(
      MediaControlsObserver(
        player = player,
        controls = controls,
        mainDispatcher = StandardTestDispatcher(testScheduler),
      ),
    )
    publish(paused)
  }

  private fun TestScope.publish(state: Player.State) {
    player.publish(state)
    runCurrent()
  }

  private class TestControls : MediaControls {
    var listener: ((Command) -> Unit)? = null
    val metadata = mutableListOf<Metadata>()
    var playback: Pair<Boolean, Long>? = null

    override fun attach(onCommand: (Command) -> Unit) {
      listener = onCommand
    }

    override fun setMetadata(metadata: Metadata) {
      this.metadata += metadata
    }

    override fun setPlayback(isPlaying: Boolean, positionMillis: Long) {
      playback = isPlaying to positionMillis
    }

    override fun detach() {
      listener = null
    }
  }
}
