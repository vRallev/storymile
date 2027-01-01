package software.ralf.storymile.playback

import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.withCompositionLocal
import app.cash.turbine.ReceiveTurbine
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.isSameInstanceAs
import assertk.assertions.isTrue
import kotlin.test.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import software.ralf.app.platform.presenter.compose.ComposePresenter
import software.ralf.app.platform.presenter.compose.test
import software.ralf.storymile.downloads.DownloadGate.Access
import software.ralf.storymile.downloads.DownloadRepository.Status
import software.ralf.storymile.downloads.LocalOpenDownloadUpsell
import software.ralf.storymile.downloads.testing.FakeDownloadGate
import software.ralf.storymile.downloads.testing.FakeDownloadRepository
import software.ralf.storymile.player.Player
import software.ralf.storymile.player.testing.FakePlaybackPreferences
import software.ralf.storymile.player.testing.FakePlayer
import software.ralf.storymile.player.testing.PreviewTestPlayer
import software.ralf.storymile.podcast.EpisodeChapter
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.PodcastEnclosure
import software.ralf.storymile.podcast.PodcastEpisode
import software.ralf.storymile.podcast.testing.FakeSavedEpisodeRepository
import software.ralf.storymile.podcastshows.LocalOpenShow
import software.ralf.storymile.sleeptimer.SleepTimer

class PlaybackPresenterImplTest {
  private val preferences = FakePlaybackPreferences()
  private val chapterRepository = PlaybackTestChapters()
  private val queue = PlaybackTestQueue()
  private val sleepTimer = PlaybackTestSleepTimer()
  private val downloads = FakeDownloadRepository()
  private val downloadGate = FakeDownloadGate()
  private val savedEpisodes = FakeSavedEpisodeRepository()

  private val PlaybackPresenterImpl.Model.player: PlaybackPresenterImpl.PlayerModel
    get() = requireNotNull(expanded).player

  private val PlaybackPresenterImpl.Model.timer: PlaybackPresenterImpl.SleepTimerModel
    get() = requireNotNull(expanded).sleepTimer

  private val PlaybackPresenterImpl.Model.progress: PlaybackPresenterImpl.SeekModel
    get() = requireNotNull(expanded).progress

  private fun presenter(player: Player) =
    PlaybackPresenterImpl(
      player = player,
      preferences = preferences,
      queue = queue,
      savedEpisodes = savedEpisodes,
      downloads = downloads,
      downloadGate = downloadGate,
      chapterRepository = chapterRepository,
      sleepTimer = sleepTimer,
    )

  @Test
  fun `playback is absent when the player has no selected episode`() = runTest {
    val player = PreviewTestPlayer()
    val presenter: PlaybackPresenter = presenter(player)

    presenter.test(this) {
      awaitItem().assertPlayback(visible = false)

      player.showPreview()
      awaitItem().assertPlayback(visible = true)

      player.hidePreview()
      awaitItem().assertPlayback(visible = false)
    }
  }

  @Test
  fun `slow playback advances the label within one media second and keeps seek targets intact`() =
    runTest {
      val audio = FakePlayer()
      val initial = Player.State(episode = queued("Current"), positionMillis = 1_400, speed = 0.5f)
      audio.publish(initial)
      presenter(audio).testPlayer(this) {
        assertThat(awaitItem().progress.displayPositionSeconds).isEqualTo(1)
        preferences.setAdjustTimesForSpeed(true)
        assertThat(awaitItem().progress.displayPositionSeconds).isEqualTo(2)
        audio.publish(initial.copy(positionMillis = 1_500))
        val progress = awaitItem().progress
        assertThat(progress.displayPositionSeconds).isEqualTo(3)
        assertThat(progress.duration).isNull()
        val _ = progress.onSeek(9)
        assertThat(audio.seekRequests).containsExactly(9_000L)
        audio.publish(initial.copy(requestedSeekPositionMillis = 9_000))
        assertThat(awaitItem().progress.displayPositionSeconds).isEqualTo(18)

        preferences.setAdjustTimesForSpeed(false)
        assertThat(awaitItem().progress.displayPositionSeconds).isEqualTo(9)
      }
    }

  @Test
  fun `collapsed and expanded controls share playback state`() = runTest {
    val presenter = presenter(PreviewTestPlayer().apply { showPreview() })

    presenter.testPlayer(this) {
      var model = awaitItem()
      assertThat(requireNotNull(model.collapsed).player).isSameInstanceAs(model.player)

      requireNotNull(model.collapsed).player.onPlayPause()
      model = awaitItem()
      assertThat(model.player.isPlaying).isFalse()

      model.player.onSpeed(1.5f)
      model = awaitItem()
      requireNotNull(model.collapsed).player.onPlayPause()
      model = awaitItem()
      assertThat(model.player.isPlaying).isTrue()
      assertThat(model.player.speed).isEqualTo(1.5f)
      assertThat(requireNotNull(model.collapsed).player).isSameInstanceAs(model.player)
    }
  }

  @Test
  fun `opening a show uses the displayed feed even when another show starts playing`() = runTest {
    val first = queued("Episode")
    val next = first.copy(feedUrl = "https://example.test/other")
    val audio = FakePlayer().apply { publish(Player.State(episode = first)) }
    val playback = presenter(audio)
    val opened = mutableListOf<EpisodeSnapshot>()
    val presenter =
      ComposePresenter<Unit, PlaybackPresenterImpl.Model> {
        withCompositionLocal(LocalOpenShow provides { opened += it }) { playback.present(Unit) }
      }

    presenter.test(this) {
      val firstAction = requireNotNull(awaitItem().player.onOpenShow)
      audio.publish(Player.State(episode = next))
      val nextAction = requireNotNull(awaitItem().player.onOpenShow)
      firstAction()
      nextAction()
      assertThat(opened).containsExactly(first, next)
      assertThat(audio.playRequests).isEmpty()
    }
  }

  @Test
  fun `the player shows timer changes and ignores stale end of episode requests`() = runTest {
    val audio = FakePlayer().apply { publish(Player.State(episode = queued("First"))) }
    presenter(audio).testPlayer(this) {
      val timer = awaitItem().timer
      assertThat(timer.state).isEqualTo(SleepTimer.State.Off)
      timer.onStart(30.minutes)
      val started = awaitItem()
      assertThat(started.timer.state)
        .isEqualTo(SleepTimer.State.Countdown(remaining = 30.minutes, duration = 30.minutes))

      sleepTimer.tick(15.minutes)
      val tick = awaitItem()
      assertThat(tick.player).isSameInstanceAs(started.player)
      tick.timer.onExtend(5.minutes)
      val extended = awaitItem().timer
      assertThat(extended.state)
        .isEqualTo(SleepTimer.State.Countdown(remaining = 20.minutes, duration = 35.minutes))

      audio.publish(Player.State(episode = queued("Next")))
      extended.onEndOfEpisode()
      val next = awaitItem().timer
      assertThat(next.state).isEqualTo(extended.state)
      next.onEndOfEpisode()
      val ending = awaitItem().timer
      assertThat(ending.state).isEqualTo(SleepTimer.State.EndOfEpisode)
      ending.onCancel()
      assertThat(awaitItem().timer.state).isEqualTo(SleepTimer.State.Off)
    }
  }

  @Test
  fun `seeking and skips stay within the current episode`() = runTest {
    val presenter = presenter(PreviewTestPlayer().apply { showPreview() })

    presenter.testPlayer(this) {
      var model = awaitItem()
      model.player.onSkipBack()
      model = awaitItem()
      assertThat(model.progress.positionSeconds).isEqualTo(739)

      model.player.onSkipForward()
      model = awaitItem()
      assertThat(model.progress.positionSeconds).isEqualTo(754)

      val _ = model.progress.onSeek(5)
      model = awaitItem()
      model.player.onSkipBack()
      model = awaitItem()
      assertThat(model.progress.positionSeconds).isEqualTo(0)

      val _ = model.progress.onSeek(checkNotNull(model.progress.durationSeconds) - 5)
      model = awaitItem()
      model.player.onSkipForward()
      model = awaitItem()
      assertThat(model.progress.positionSeconds).isEqualTo(model.progress.durationSeconds)

      val _ = model.progress.onSeek(-100)
      model = awaitItem()
      assertThat(model.progress.positionSeconds).isEqualTo(0)

      val _ = model.progress.onSeek(Int.MAX_VALUE)
      model = awaitItem()
      assertThat(model.progress.positionSeconds).isEqualTo(model.progress.durationSeconds)
    }
  }

  @Test
  fun `chapters follow progress and pending seeks until the episode changes`() = runTest {
    val audio = FakePlayer()
    val episode = queued("First")
    val initial = Player.State(episode = episode, positionMillis = 1_400)
    audio.publish(initial)
    val intro = EpisodeChapter(title = "Intro", start = 1_500.milliseconds, end = 2.seconds)
    val interview = EpisodeChapter(title = "Interview", start = 3_125.milliseconds)

    presenter(audio).testPlayer(this) {
      assertThat(awaitItem().player.chapters).isEmpty()
      chapterRepository.chapters(episode).value = listOf(intro, interview)
      val loaded = awaitItem().player
      assertThat(loaded.chapters).containsExactly(intro, interview)
      assertThat(loaded.activeChapterIndex).isEqualTo(-1)
      audio.publish(initial.copy(positionMillis = 1_500))
      assertThat(awaitItem().player.activeChapterIndex).isEqualTo(0)
      audio.publish(initial.copy(positionMillis = 2_000))
      assertThat(awaitItem().player.activeChapterIndex).isEqualTo(-1)

      loaded.onChapter(interview)
      assertThat(audio.seekRequests).containsExactly(3_125L)
      audio.publish(initial.copy(requestedSeekPositionMillis = 3_125))
      assertThat(awaitItem().player.activeChapterIndex).isEqualTo(1)

      audio.publish(Player.State(episode = episode.copy(feedUrl = "https://example.com/other")))
      loaded.onChapter(intro)
      assertThat(audio.seekRequests).containsExactly(3_125L)
      val next = awaitItem().player
      assertThat(next.chapters).isEmpty()
      assertThat(next.activeChapterIndex).isEqualTo(-1)
    }
  }

  @Test
  fun `seek controls from the previous episode cannot reposition the next episode`() = runTest {
    val player = FakePlayer()
    val presenter = presenter(player)
    player.publish(Player.State(episode = queued("First")))
    presenter.testPlayer(this) {
      val previous = awaitItem()
      player.publish(Player.State(episode = queued("Next")))

      assertThat(previous.progress.onSeek(90)).isNull()
      previous.player.onSkipBack()
      previous.player.onSkipForward()
      assertThat(player.seekRequests).isEmpty()

      val _ = awaitItem().progress.onSeek(5)
      assertThat(player.seekRequests).isEqualTo(listOf(5_000L))
    }
  }

  @Test
  fun `subsecond progress keeps the current model and skips from the latest audio position`() =
    runTest {
      val player = FakePlayer()
      val initial = Player.State(episode = queued("Current"), positionMillis = 1_100)
      player.publish(initial)
      val presenter = presenter(player)
      var presentations = 0
      ComposePresenter<Unit, PlaybackPresenterImpl.Model> {
          val model = presenter.present(it)
          SideEffect { presentations++ }
          model
        }
        .test(this) {
          val model = awaitItem().player
          val beforeTick = presentations
          player.publish(initial.copy(positionMillis = 1_950))
          runCurrent()
          expectNoEvents()
          assertThat(presentations).isEqualTo(beforeTick)
          model.onSkipForward()
          assertThat(player.seekRequests).isEqualTo(listOf(16_950L))

          player.publish(initial.copy(positionMillis = 1_990, playWhenReady = true))
          val playing = awaitItem().player
          assertThat(playing.isPlaying).isTrue()
          player.publish(initial.copy(positionMillis = 2_000, playWhenReady = true))
          val tick = awaitItem()
          assertThat(tick.progress.positionSeconds).isEqualTo(2)
          assertThat(tick.player).isSameInstanceAs(playing)
          // The pause action is available while buffering, but the meter waits for audio.
          assertThat(tick.progress.isPlaying).isFalse()
          player.publish(
            initial.copy(positionMillis = 2_000, playWhenReady = true, isPlaying = true),
          )
          assertThat(awaitItem().progress.isPlaying).isTrue()
        }
    }

  @Test
  fun `queue selection keeps the show speed until reset`() = runTest {
    val presenter = presenter(PreviewTestPlayer().apply { showPreview() })

    presenter.testPlayer(this) {
      var player = awaitItem().player
      val originalQueue = player.queuedEpisodes
      val nextEpisode = originalQueue[2]
      player.onPlayPause()
      player = awaitItem().player
      player.onSpeed(1.5f)
      player = awaitItem().player

      player.onEpisode(nextEpisode)
      val model = awaitItem()
      player = model.player
      assertThat(player.currentEpisode).isEqualTo(nextEpisode)
      assertThat(model.progress.durationSeconds)
        .isEqualTo(checkNotNull(nextEpisode.episode.duration).inWholeSeconds.toInt())
      assertThat(model.progress.positionSeconds).isEqualTo(0)
      assertThat(player.queuedEpisodes).isEqualTo(originalQueue)
      assertThat(player.isPlaying).isTrue()
      assertThat(player.speed).isEqualTo(1.5f)
      assertThat(player.useDefaultSpeed).isFalse()
      assertThat(requireNotNull(model.collapsed).player).isSameInstanceAs(player)

      player.onUseDefaultSpeedChange(true)
      player = awaitItem().player
      assertThat(player.speed).isEqualTo(1f)
      assertThat(player.useDefaultSpeed).isTrue()
      player.onUseDefaultSpeedChange(false)
      player = awaitItem().player
      assertThat(player.speed).isEqualTo(1f)
      assertThat(player.useDefaultSpeed).isFalse()
    }
  }

  @Test
  fun `a late speed edit cannot override the next show`() = runTest {
    val audio = FakePlayer()
    val first = queued("First")
    audio.publish(Player.State(episode = first))
    val presenter = presenter(audio)
    presenter.testPlayer(this) {
      val previous = awaitItem().player
      audio.publish(Player.State(episode = first.copy(feedUrl = "https://example.com/other")))
      awaitItem()
      previous.onSpeed(1.7f)
      previous.onUseDefaultSpeedChange(false)
      previous.onUseDefaultSpeedChange(true)
      assertThat(audio.speedRequests).isEmpty()
      assertThat(audio.useDefaultSpeedCount).isEqualTo(0)
    }
  }

  @Test
  fun `playback presents Library Queue metadata and plays the chosen entry`() = runTest {
    val player = FakePlayer()
    val presenter = presenter(player)

    presenter.testPlayer(this) {
      awaitItem().assertPlayback(visible = false)

      val current = queued("Current episode")
      val next = queued("Next episode")
      player.publish(Player.State(episode = current, queuedEpisodes = listOf(current, next)))
      val model = awaitItem()
      model.assertPlayback(visible = true)
      assertThat(requireNotNull(model.collapsed).player).isSameInstanceAs(model.player)
      assertThat(model.player.currentEpisode).isEqualTo(current)
      assertThat(model.player.description).isEqualTo("Notes about Current episode")
      assertThat(model.player.queuedEpisodes).containsExactly(current, next)
      model.player.onEpisode(next)
      assertThat(player.playRequests).isEqualTo(listOf(next))

      player.publish(Player.State())
      awaitItem().assertPlayback(visible = false)
    }
  }

  @Test
  fun `queue actions follow episode identity after a reorder or playback advance`() = runTest {
    val first = queued("First")
    val second = first.copy(feedUrl = "https://example.com/other-feed")
    val third = queued("Third")
    val audio = FakePlayer()
    val removed = queued("Removed")
    audio.publish(
      Player.State(episode = removed, queuedEpisodes = listOf(removed, first, second, third)),
    )
    val presenter = presenter(audio)
    presenter.testPlayer(this) {
      val previous = awaitItem().player
      val updated = second.copy(podcastTitle = "Updated show title")
      audio.publish(Player.State(episode = first, queuedEpisodes = listOf(third, first, updated)))

      // Finish gestures from the old frame before the presenter has seen the new one.
      previous.onEpisode(first)
      previous.onReorder(first, third)
      previous.onReorder(third, first)
      previous.onEpisode(second)
      previous.onReorder(second, third)
      previous.onReorder(removed, third)
      previous.onReorder(first, removed)
      previous.onEpisode(removed)

      assertThat(audio.playRequests).containsExactly(updated)
      assertThat(queue.moves).containsExactly(first to third, third to first, updated to third)
      assertThat(awaitItem().player.queuedEpisodes).containsExactly(third, first, updated)
    }
  }

  @Test
  fun `bookmark follows the current feed and episode when playback changes`() = runTest {
    val current = queued("Current")
    val otherFeed = current.copy(feedUrl = "https://example.com/other-feed")
    val player = FakePlayer().apply { publish(Player.State(episode = current)) }
    val presenter = presenter(player)

    presenter.testPlayer(this) {
      assertThat(awaitItem().player.onBookmark).isNull()
      savedEpisodes.load(listOf(otherFeed))
      val ready = awaitItem().player
      assertThat(ready.isBookmarked).isFalse()
      checkNotNull(ready.onBookmark)()
      assertThat(awaitItem().player.isBookmarked).isTrue()
      assertThat(checkNotNull(savedEpisodes.episodes.value)).containsExactly(current, otherFeed)

      player.publish(Player.State(episode = queued("Next")))
      assertThat(awaitItem().player.isBookmarked).isFalse()
      player.publish(Player.State(episode = current.copy(podcastTitle = "Updated show title")))
      val restored = awaitItem().player
      assertThat(restored.isBookmarked).isTrue()
      checkNotNull(restored.onBookmark)()
      assertThat(awaitItem().player.isBookmarked).isFalse()
      assertThat(checkNotNull(savedEpisodes.episodes.value)).containsExactly(otherFeed)
    }
  }

  @Test
  fun `download progress updates the expanded player without replacing the mini-player`() =
    runTest {
      val episode = queued("Downloading")
      val player = FakePlayer().apply { publish(Player.State(episode = episode)) }
      downloads.download(episode)
      val state = downloads.state.value
      val row = state.downloads.single()
      presenter(player).testPlayer(this) {
        val bar = requireNotNull(awaitItem().collapsed)
        for (bytes in listOf(64L, 128L)) {
          val progress = Status.Downloading(bytes = bytes, total = 256L)
          downloads.setState(state.copy(downloads = listOf(row.copy(status = progress))))
          val next = awaitItem()
          assertThat(next.expanded?.download?.status).isEqualTo(progress)
          assertThat(requireNotNull(next.collapsed)).isSameInstanceAs(bar)
        }
      }
    }

  @Test
  fun `the player tracks downloads by feed and keeps existing copies after access is lost`() =
    runTest {
      val first = queued("Current")
      val second = first.copy(feedUrl = "https://example.com/other-feed")
      downloads.download(first)
      val state = downloads.state.value
      val completed = state.downloads.single().copy(status = Status.Complete(128))
      downloads.setState(state.copy(downloads = listOf(completed)))
      val audio = Player.State(episode = second, queuedEpisodes = listOf(first, second))
      val player = FakePlayer().apply { publish(audio) }
      val playback = presenter(player)
      var offers = 0
      val openOffer: () -> Unit = { offers++ }
      val host =
        ComposePresenter<Unit, PlaybackPresenterImpl.Model> {
          withCompositionLocal(LocalOpenDownloadUpsell provides openOffer) {
            playback.present(Unit)
          }
        }

      host.test(this) {
        val current = requireNotNull(awaitItem().expanded)
        assertThat(current.player.downloadedEpisodes).isEqualTo(setOf(first.episodeKey))
        assertThat(current.download?.status).isNull()
        assertThat(current.download?.onClick).isNotNull()

        downloadGate.setAccess(Access.LOCKED)
        val locked = checkNotNull(awaitItem().expanded?.download)
        assertThat(locked.requiresPlus).isTrue()
        checkNotNull(locked.onClick)()
        assertThat(offers).isEqualTo(1)
        assertThat(downloads.state.value.downloads).containsExactly(completed)
        player.publish(audio.copy(episode = first))
        val downloaded = requireNotNull(awaitItem().expanded)
        assertThat(downloaded.download?.status).isEqualTo(completed.status)
        assertThat(downloaded.download?.onClick).isNull()
        assertThat(downloaded.player.downloadedEpisodes).isEqualTo(setOf(first.episodeKey))

        downloadGate.setAccess(Access.UNAVAILABLE)
        assertThat(requireNotNull(awaitItem().expanded).download).isNull()
      }
    }

  private fun queued(title: String) =
    EpisodeSnapshot(
      feedUrl = "https://example.com/feed",
      podcastTitle = "Podcast",
      artworkUrl = "https://example.com/cover.png",
      episode =
        PodcastEpisode(
          id = title,
          title = title,
          description = "<p>Notes about $title</p>",
          author = null,
          artworkUrl = null,
          publishedAt = null,
          duration = null,
          enclosure =
            PodcastEnclosure(url = "https://example.com/audio.mp3", type = null, length = null),
        ),
    )

  private fun PlaybackPresenter.Model.assertPlayback(visible: Boolean) {
    if (visible) {
      assertThat(collapsed).isNotNull()
      assertThat(expanded).isNotNull()
    } else {
      assertThat(collapsed).isNull()
      assertThat(expanded).isNull()
    }
  }

  private suspend fun PlaybackPresenterImpl.testPlayer(
    scope: TestScope,
    validate: suspend ReceiveTurbine<PlaybackPresenterImpl.Model>.() -> Unit,
  ) {
    ComposePresenter<Unit, PlaybackPresenterImpl.Model> { present(it) }
      .test(scope, validate = validate)
  }
}
