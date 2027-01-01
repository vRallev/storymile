package software.ralf.storymile.player

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import app.cash.turbine.test
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isTrue
import kotlin.test.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.asClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.buildTestScope
import software.ralf.app.platform.scope.coroutine.destroyAndWait
import software.ralf.app.platform.scope.runTestWithScope
import software.ralf.storymile.downloads.DownloadedAudio
import software.ralf.storymile.http.HttpClient
import software.ralf.storymile.http.HttpResponse
import software.ralf.storymile.player.testing.FakePlaybackPreferences
import software.ralf.storymile.podcast.EpisodeHistoryRepository
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.podcast.EpisodeProgress
import software.ralf.storymile.podcast.EpisodeProgressRepository
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.LocalEpisodeId
import software.ralf.storymile.podcast.PodcastEnclosure
import software.ralf.storymile.podcast.PodcastEpisode
import software.ralf.storymile.podcast.QueueRepository
import software.ralf.storymile.podcast.progress
import software.ralf.storymile.podcast.testing.FakeEpisodeHistoryRepository
import software.ralf.storymile.storage.Storage
import software.ralf.storymile.storage.testing.FakeStorage

class PlayerImplTest {
  private val episodes = (1..3).map { episode(it) }

  @Test
  fun `a paused queue entry and playback both use the downloaded episode identity`() =
    runTestWithScope { scope ->
      val first = episodes.first()
      val files = FakeStorage()
      val store =
        episodeStore(
          files = files,
          openAudio = { key ->
            if (key == first.episodeKey) TestDownloadedFile(byteArrayOf(5)) else null
          },
        )
      val player: Player =
        player(
          scope = scope,
          audio = FakeAudioPlayer(),
          episodeByteStore = lazy { store },
        )
      runCurrent()
      assertThat(player.state.value.episode).isEqualTo(first)
      assertThat(files.firstCachedChunk(first)).isNull()

      player.play(first)
      runCurrent()
      val playback =
        store.open(
          source = first.episode.enclosure.url,
          cacheKey =
            EpisodeByteStore.cacheKey(feedUrl = first.feedUrl, episodeId = first.episode.id),
        )
      assertThat(playback.read(position = 0, maxBytes = 1).toList()).isEqualTo(listOf<Byte>(5))
      playback.close()
      assertThat(files.firstCachedChunk(first)).isNull()
    }

  @Test
  fun `the paused player caches only the current queue entry`() = runTestWithScope { scope ->
    val (first, second) = episodes
    val files = FakeStorage()
    val queue = TestQueue()
    val audio = FakeAudioPlayer()
    val player: Player =
      player(
        scope = scope,
        audio = audio,
        queue = queue,
        episodeByteStore = lazy { episodeStore(files) },
      )
    runCurrent()

    queue.publish(listOf(first, second))
    runCurrent()
    assertThat(player.state.value.episode).isEqualTo(first)
    assertThat(player.state.value.playWhenReady).isFalse()
    assertThat(files.firstCachedChunk(first)).isEqualTo(listOf<Byte>(1))
    assertThat(files.firstCachedChunk(second)).isNull()

    queue.publish(listOf(second))
    runCurrent()
    assertThat(player.state.value.episode).isEqualTo(second)
    assertThat(player.state.value.playWhenReady).isFalse()
    assertThat(files.firstCachedChunk(first)).isNull()
    assertThat(files.firstCachedChunk(second)).isEqualTo(listOf<Byte>(1))

    val refreshed = second.copy(episode = second.episode.copy(id = "new-guid"))
    queue.refresh(previous = second, replacement = refreshed)
    runCurrent()
    assertThat(player.state.value.episode).isEqualTo(refreshed)
    assertThat(files.firstCachedChunk(second)).isNull()
    assertThat(files.firstCachedChunk(refreshed)).isEqualTo(listOf<Byte>(1))
    assertThat(audio.sources.isEmpty()).isTrue()

    queue.publish(emptyList())
    runCurrent()
    assertThat(player.state.value.episode).isNull()
    assertThat(files.firstCachedChunk(refreshed)).isNull()
  }

  @Test
  fun `retrying a failed queue write starts the new first episode when progress arrives`() =
    runTestWithScope { scope ->
      val first = episodes.first()
      val next = episode(4)
      val queue = TestQueue(episodes).apply { submitWrite = {} }
      val audio = FakeAudioPlayer()
      val player: Player = player(scope = scope, audio = audio, queue = queue)
      runCurrent()
      player.play(first)
      runCurrent()

      player.play(next)
      runCurrent()
      assertThat(queue.episodes.value).isEqualTo(episodes)
      assertThat(player.state.value.episode).isEqualTo(first)

      queue.submitWrite = { it() }
      player.play(next)
      player.play(first)
      queue.setProgressLoaded(false)
      runCurrent()
      assertThat(queue.episodes.value).isEqualTo(listOf(next) + episodes)
      assertThat(player.state.value.episode).isEqualTo(first)

      queue.setProgressLoaded(true)
      runCurrent()
      assertThat(player.state.value.episode).isEqualTo(next)
      assertThat(player.state.value.isPlaying).isTrue()
      assertThat(player.state.value.queuedEpisodes).isEqualTo(listOf(next) + episodes)
    }

  @Test
  fun `playing a queued episode waits for saved progress without saving it again`() =
    runTestWithScope { scope ->
      val second = episodes[1]
      val queue = TestQueue(episodes).apply { submitWrite = { error("Episode is already queued") } }
      val progress = checkNotNull(queue.progress(second)).copy(position = 4_500.milliseconds)
      queue.saveProgress(episode = second, progress = progress)
      queue.setProgressLoaded(false)
      val audio = FakeAudioPlayer()
      val player: Player = player(scope = scope, audio = audio, queue = queue)
      runCurrent()

      player.play(second)
      runCurrent()
      assertThat(audio.sources.isEmpty()).isTrue()

      queue.setProgressLoaded(true)
      runCurrent()
      assertThat(player.state.value.episode).isEqualTo(second)
      assertThat(player.state.value.isPlaying).isTrue()
      assertThat(player.state.value.positionMillis).isEqualTo(4_500L)
      assertThat(player.state.value.queuedEpisodes).isEqualTo(episodes)
    }

  @Test
  fun `playing a queued episode preserves its place and resumes the loaded audio`() =
    runTestWithScope { scope ->
      val second = episodes[1]
      val queue = TestQueue(episodes)
      val audio = FakeAudioPlayer().apply { completePlay = false }
      val player: Player = player(scope = scope, audio = audio, queue = queue)
      runCurrent()
      player.play(second.copy(podcastTitle = "Updated show title"))
      player.play(second)
      runCurrent()
      assertThat(player.state.value.episode).isEqualTo(second)
      assertThat(player.state.value.playWhenReady).isTrue()
      assertThat(player.state.value.isPlaying).isFalse()

      audio.publish { it.copy(isReady = true, isPlaying = true, positionMillis = 2_345) }
      runCurrent()
      val playing = player.state.value
      player.play(second)
      runCurrent()
      assertThat(player.state.value).isEqualTo(playing)

      player.togglePlayback()
      runCurrent()
      audio.completePlay = true
      player.play(second)
      runCurrent()
      assertThat(player.state.value.isPlaying).isTrue()
      assertThat(player.state.value.positionMillis).isEqualTo(2_345L)
      assertThat(queue.episodes.value).isEqualTo(episodes)
      assertThat(player.state.value.queuedEpisodes).isEqualTo(episodes)
      assertThat(audio.sources).isEqualTo(listOf(second.episode.enclosure.url))
    }

  @Test
  fun `an earlier queue write cannot replace a newer play selection`() = runTestWithScope { scope ->
    val writes = mutableListOf<() -> Unit>()
    val queue = TestQueue(episodes).apply { submitWrite = { writes += it } }
    val audio = FakeAudioPlayer()
    val player: Player = player(scope = scope, audio = audio, queue = queue)
    runCurrent()
    val newEpisode = episode(4)
    val selected = episodes[1]

    player.play(newEpisode)
    player.play(selected)
    writes.single().invoke()
    runCurrent()
    assertThat(queue.episodes.value).isEqualTo(listOf(newEpisode) + episodes)
    assertThat(player.state.value.episode).isEqualTo(selected)
    assertThat(audio.sources).isEqualTo(listOf(selected.episode.enclosure.url))
  }

  @Test
  fun `the first queue entry stays paused until play loads its resolved source`() =
    runTestWithScope { scope ->
      val audio = FakeAudioPlayer()
      val first = episodes.first()
      val localSource = "file:///bundled/episode.mp3"
      val files = FakeStorage()
      val player: Player =
        player(
          scope = scope,
          audio = audio,
          audioSourceResolver =
            AudioSourceResolver {
              if (it == first.episode.enclosure.url) localSource else it
            },
          episodeByteStore = lazy { episodeStore(files) },
        )
      runCurrent()
      assertThat(player.state.value.positionMillis).isEqualTo(0L)
      assertThat(player.state.value.isPlaying).isFalse()
      assertThat(player.state.value.speed).isEqualTo(1f)
      assertThat(player.state.value.episode).isEqualTo(first)
      assertThat(audio.sources).isEqualTo(emptyList())
      assertThat(files.firstCachedChunk(first)).isNull()
      player.togglePlayback()
      runCurrent()
      assertThat(audio.sources.single()).isEqualTo(localSource)
    }

  @Test
  fun `rewind starts at five minutes and uses the current selection once`() =
    runTestWithScope { scope ->
      val preferences = FakePlaybackPreferences().apply { setRewindOnResumeSeconds(5) }
      val audio = FakeAudioPlayer()
      val player = player(scope = scope, audio = audio, playbackPreferences = preferences)
      runCurrent()
      player.togglePlayback()
      audio.publish { it.copy(isReady = true, positionMillis = 21_500L) }
      runCurrent()

      player.togglePlayback()
      advanceTimeBy(5.minutes - 1.milliseconds)
      player.togglePlayback()
      runCurrent()
      assertThat(audio.seekCount).isEqualTo(0)
      assertThat(player.state.value.positionMillis).isEqualTo(21_500L)

      player.togglePlayback()
      advanceTimeBy(5.minutes)
      preferences.setRewindOnResumeSeconds(15)
      assertThat(player.state.value.positionMillis).isEqualTo(21_500L)
      player.play(episodes.first())
      runCurrent()
      assertThat(player.state.value.positionMillis).isEqualTo(6_500L)
      assertThat(audio.seekCount).isEqualTo(1)

      player.togglePlayback()
      player.togglePlayback()
      runCurrent()
      assertThat(audio.seekCount).isEqualTo(1)
      assertThat(player.state.value.isPlaying).isTrue()
    }

  @Test
  fun `a seek after a long pause resumes at the selected chapter`() = runTestWithScope { scope ->
    val preferences = FakePlaybackPreferences().apply { setRewindOnResumeSeconds(10) }
    val audio = FakeAudioPlayer()
    val player: Player = player(scope = scope, audio = audio, playbackPreferences = preferences)
    runCurrent()
    player.togglePlayback()
    audio.publish { it.copy(isReady = true, positionMillis = 30_000L) }
    runCurrent()

    player.togglePlayback()
    advanceTimeBy(5.minutes)
    player.seekTo(754_000L)
    runCurrent()
    assertThat(player.state.value.requestedSeekPositionMillis).isNull()
    assertThat(player.state.value.isPlaying).isFalse()

    player.togglePlayback()
    runCurrent()
    assertThat(player.state.value.positionMillis).isEqualTo(754_000L)
    assertThat(player.state.value.isPlaying).isTrue()
    assertThat(audio.seekCount).isEqualTo(1)
  }

  @Test
  fun `a native pause can rewind to the start but buffering does not count as a pause`() =
    runTestWithScope { scope ->
      val preferences = FakePlaybackPreferences().apply { setRewindOnResumeSeconds(30) }
      val audio = FakeAudioPlayer()
      val player = player(scope = scope, audio = audio, playbackPreferences = preferences)
      runCurrent()
      player.togglePlayback()
      runCurrent()
      audio.publish { it.copy(isReady = true, isPlaying = false, positionMillis = 8_000) }
      advanceTimeBy(6.minutes)
      audio.pause()
      runCurrent()
      player.togglePlayback()
      runCurrent()
      assertThat(player.state.value.positionMillis).isEqualTo(8_000L)

      audio.pause()
      advanceTimeBy(6.minutes)
      player.togglePlayback()
      runCurrent()
      assertThat(player.state.value.positionMillis).isEqualTo(0L)
      assertThat(audio.seekCount).isEqualTo(1)
    }

  @Test
  fun `cold playback waits for the saved rewind setting before seeking`() =
    runTestWithScope { scope ->
      val first = episodes.first()
      val queue = TestQueue(episodes)
      val saved = checkNotNull(queue.progress(first)).copy(position = 36.seconds)
      queue.saveProgress(episode = first, progress = saved)
      val settings = MutableStateFlow(PlaybackPreferences.State(isRewindOnResumeReady = false))
      val preferences =
        object : PlaybackPreferences by FakePlaybackPreferences() {
          override val state: StateFlow<PlaybackPreferences.State> = settings
        }
      val audio = FakeAudioPlayer()
      val player =
        player(scope = scope, audio = audio, queue = queue, playbackPreferences = preferences)
      player.play(first)
      runCurrent()
      assertThat(audio.sources).isEqualTo(emptyList())
      assertThat(queue.progress(first)).isEqualTo(saved)

      settings.value = PlaybackPreferences.State(rewindOnResumeSeconds = 10)
      runCurrent()
      assertThat(audio.state.value.positionMillis).isEqualTo(26_000L)
      assertThat(player.state.value.seekablePositionMillis).isEqualTo(36_000L)
      assertThat(audio.seekCount).isEqualTo(1)
    }

  @Test
  fun `a cold start restores the last played episode and its position after a feed refresh`() =
    runTest {
      val (first, second, third) = episodes
      val queue = TestQueue(episodes)
      val storage = PlayerStorage()
      val audio = FakeAudioPlayer()
      withPlayer(storage = storage, queue = queue, audio = audio) { player ->
        player.play(second)
        runCurrent()
        audio.publish { it.copy(isReady = true, positionMillis = 12_345L) }
        runCurrent()
      }

      val refreshed = second.copy(episode = second.episode.copy(id = "new-guid"))
      queue.refresh(previous = second, replacement = refreshed)
      val reopenedAudio = FakeAudioPlayer()
      withPlayer(storage = storage, queue = queue, audio = reopenedAudio) { player ->
        assertThat(player.state.value.episode).isEqualTo(refreshed)
        assertThat(player.state.value.positionMillis).isEqualTo(12_345L)
        assertThat(player.state.value.isPlaying).isFalse()
        assertThat(reopenedAudio.sources).isEqualTo(emptyList())

        queue.publish(listOf(third, first, refreshed))
        runCurrent()
        assertThat(player.state.value.episode).isEqualTo(refreshed)
        player.togglePlayback()
        runCurrent()
        assertThat(reopenedAudio.sources.single()).isEqualTo(refreshed.episode.enclosure.url)
        assertThat(reopenedAudio.state.value.positionMillis).isEqualTo(12_345L)
      }
    }

  @Test
  fun `pause cancels pending and buffering playback without resuming a paused episode`() =
    runTestWithScope { scope ->
      val (first, second) = episodes
      val queue = TestQueue(episodes).apply { setProgressLoaded(false) }
      val audio = FakeAudioPlayer().apply { completePlay = false }
      val player = player(scope = scope, audio = audio, queue = queue)
      player.play(second)
      player.pause()
      queue.setProgressLoaded(true)
      runCurrent()
      assertThat(player.state.value.episode).isEqualTo(first)
      assertThat(audio.sources).isEqualTo(emptyList())

      player.play(first)
      runCurrent()
      assertThat(player.state.value.playWhenReady).isTrue()
      player.pause()
      player.pause()
      runCurrent()
      assertThat(audio.wantsPlayback).isFalse()
      assertThat(player.state.value.playWhenReady).isFalse()
    }

  @Test
  fun `an early play request is remembered once the transport starts playing`() = runTest {
    val second = episodes[1]
    val queue = TestQueue(episodes)
    val storage = PlayerStorage()
    val scope = Scope.buildTestScope(this)
    val audio = FakeAudioPlayer().apply { completePlay = false }
    try {
      val player = player(scope = scope, audio = audio, queue = queue, storage = storage)
      player.play(second)
      runCurrent()
      assertThat(player.state.value.isPlaying).isFalse()
      audio.publish { it.copy(isReady = true, isPlaying = true) }
      runCurrent()
    } finally {
      scope.destroyAndWait()
    }

    withPlayer(storage = storage, queue = queue) { reopened ->
      assertThat(reopened.state.value.episode).isEqualTo(second)
    }
  }

  @Test
  fun `a brief start is remembered even if the next episode buffers immediately`() = runTest {
    val (_, second, third) = episodes
    val queue = TestQueue(episodes)
    val storage = PlayerStorage()
    val audio = FakeAudioPlayer()
    withPlayer(storage = storage, queue = queue, audio = audio) { player ->
      player.play(second)
      audio.completePlay = false
      player.play(third)
      runCurrent()
    }

    withPlayer(storage = storage, queue = queue) { player ->
      assertThat(player.state.value.episode).isEqualTo(second)
    }
  }

  @Test
  fun `pausing during buffering keeps the previous playing episode for cold start`() = runTest {
    val (_, second, third) = episodes
    val queue = TestQueue(episodes)
    val storage = PlayerStorage()
    val audio = FakeAudioPlayer()
    withPlayer(storage = storage, queue = queue, audio = audio) { player ->
      player.play(second)
      runCurrent()
      assertThat(player.state.value.isPlaying).isTrue()

      audio.completePlay = false
      player.play(third)
      runCurrent()
      assertThat(player.state.value.playWhenReady).isTrue()
      assertThat(player.state.value.isPlaying).isFalse()
      player.togglePlayback()
      runCurrent()
    }

    withPlayer(storage = storage, queue = queue) { player ->
      assertThat(player.state.value.episode).isEqualTo(second)
      assertThat(player.state.value.playWhenReady).isFalse()
    }
  }

  @Test
  fun `a cold start restores the automatically advanced episode while it remains queued`() =
    runTest {
      val (first, second, third) = episodes
      val queue = TestQueue(episodes)
      val storage = PlayerStorage()
      val audio = FakeAudioPlayer()
      withPlayer(storage = storage, queue = queue, audio = audio) { player ->
        player.togglePlayback()
        runCurrent()
        audio.finish()
        runCurrent()
      }

      withPlayer(storage = storage, queue = queue) { player ->
        assertThat(player.state.value.episode).isEqualTo(second)
      }
      queue.publish(listOf(third, first))
      withPlayer(storage = storage, queue = queue) { player ->
        assertThat(player.state.value.episode).isEqualTo(third)
        assertThat(player.state.value.isPlaying).isFalse()
      }
    }

  @Test
  fun `switching to direct playback removes the previous episode cache`() =
    runTestWithScope { scope ->
      val (first, second) = episodes
      val files = FakeStorage()
      val store = episodeStore(files)
      val audio = FakeAudioPlayer()
      val directSource = "file:///bundled/second.mp3"
      val player: Player =
        player(
          scope = scope,
          audio = audio,
          audioSourceResolver =
            AudioSourceResolver { if (it == second.episode.enclosure.url) directSource else it },
          episodeByteStore = lazy { store },
        )
      runCurrent()

      player.play(first)
      runCurrent()
      val firstKey =
        EpisodeByteStore.cacheKey(feedUrl = first.feedUrl, episodeId = first.episode.id)
      val reader = store.open(source = first.episode.enclosure.url, cacheKey = firstKey)
      assertThat(reader.read(position = 0, maxBytes = 1).toList()).isEqualTo(listOf<Byte>(1))
      reader.close()
      assertThat(files.fileContent("$firstKey/0")?.toList()).isEqualTo(listOf<Byte>(1))

      player.togglePlayback()
      player.play(first)
      runCurrent()
      assertThat(files.fileContent("$firstKey/0")?.toList()).isEqualTo(listOf<Byte>(1))

      player.play(second)
      runCurrent()
      assertThat(audio.sources.last()).isEqualTo(directSource)
      assertThat(player.state.value.episode).isEqualTo(second)
      assertThat(files.fileContent("$firstKey/0")).isNull()
    }

  @Test
  fun `an empty queue does not create an audio transport`() = runTestWithScope { scope ->
    val transport = lazy<AudioPlayer> { error("An empty queue must not create a player") }
    val queue = TestQueue()
    lateinit var player: Player
    val lastPlayedEpisode = LastPlayedEpisode(player = lazy { player }, storage = PlayerStorage())
    player =
      PlayerImpl(
          audioPlayer = transport,
          queueRepository = queue,
          progressRepository = queue,
          lastPlayedEpisode = lastPlayedEpisode,
          audioSourceResolver =
            AudioSourceResolver { error("An empty queue must not resolve audio") },
          episodeByteStore = lazy { error("An empty queue must not create an episode cache") },
          playbackPreferences = FakePlaybackPreferences(),
          mainDispatcher = StandardTestDispatcher(testScheduler),
          resumeRewind = resumeRewind(),
        )
        .also { scope.register(it) }
    scope.register(lastPlayedEpisode)
    scope.register(EpisodeProgressRecorder(player = player, repository = queue))
    runCurrent()
    player.togglePlayback()
    player.seekTo(123)
    player.setSpeed(2f)
    assertThat(player.state.value).isEqualTo(Player.State())
    scope.destroy()
    assertThat(transport.isInitialized()).isFalse()
  }

  @Test
  fun `restored progress stays paused and survives loading until audio applies the seek`() =
    runTestWithScope { scope ->
      val first = episode(number = 1, duration = 20_000.milliseconds)
      val queue = TestQueue(listOf(first))
      val saved = requireNotNull(queue.progress(first)).copy(position = 22_300.milliseconds)
      queue.saveProgress(episode = first, progress = saved)
      queue.setProgressLoaded(false)
      val audio = FakeAudioPlayer().apply { completeSeek = false }
      val player: Player = player(scope = scope, audio = audio, queue = queue)
      runCurrent()
      assertThat(player.state.value.episode).isNull()

      queue.setProgressLoaded(true)
      runCurrent()
      assertThat(player.state.value.episode).isEqualTo(first)
      assertThat(player.state.value.positionMillis).isEqualTo(saved.position.inWholeMilliseconds)
      assertThat(player.state.value.durationMillis).isEqualTo(0L)
      assertThat(player.state.value.seekablePositionMillis)
        .isEqualTo(saved.position.inWholeMilliseconds)
      assertThat(player.state.value.isPlaying).isFalse()
      assertThat(audio.sources.isEmpty()).isTrue()

      player.togglePlayback()
      runCurrent()
      assertThat(player.state.value.requestedSeekPositionMillis)
        .isEqualTo(saved.position.inWholeMilliseconds)
      audio.publish { it.copy(positionMillis = 0, isReady = true) }
      runCurrent()
      assertThat(player.state.value.positionMillis).isEqualTo(saved.position.inWholeMilliseconds)
      assertThat(queue.progress(first)).isEqualTo(saved)
      audio.publish {
        it.copy(positionMillis = 22_250, appliedSeekRequestId = audio.lastSeekRequestId)
      }
      runCurrent()
      assertThat(player.state.value.requestedSeekPositionMillis).isNull()
      assertThat(player.state.value.positionMillis).isEqualTo(22_250L)
    }

  @Test
  fun `seeking before play overrides restored progress and survives a queue reorder`() =
    runTestWithScope { scope ->
      val first = episode(number = 1, duration = 20_000.milliseconds)
      val second = episodes[1]
      val queue = TestQueue(listOf(first, second))
      val saved = requireNotNull(queue.progress(first)).copy(position = 5_000.milliseconds)
      queue.saveProgress(episode = first, progress = saved)
      val audio = FakeAudioPlayer()
      val player: Player = player(scope = scope, audio = audio, queue = queue)
      runCurrent()

      player.seekTo(12_000)
      player.seekTo(23_456)
      queue.publish(listOf(second, first))
      runCurrent()
      assertThat(player.state.value.requestedSeekPositionMillis).isEqualTo(23_456L)
      assertThat(player.state.value.positionMillis).isEqualTo(5_000L)
      assertThat(player.state.value.playWhenReady).isFalse()
      assertThat(audio.sources.isEmpty()).isTrue()
      assertThat(queue.progress(first)).isEqualTo(saved)

      player.togglePlayback()
      runCurrent()
      assertThat(player.state.value.episode).isEqualTo(first)
      assertThat(audio.state.value.positionMillis).isEqualTo(23_456L)
      assertThat(player.state.value.requestedSeekPositionMillis).isNull()
      assertThat(queue.progress(first)?.position).isEqualTo(23_456.milliseconds)
    }

  @Test
  fun `playing another episode discards a seek made before play`() = runTestWithScope { scope ->
    val audio = FakeAudioPlayer()
    val player: Player = player(scope = scope, audio = audio)
    runCurrent()
    player.seekTo(12_345)
    player.play(episodes[1])
    runCurrent()
    assertThat(player.state.value.episode).isEqualTo(episodes[1])
    assertThat(audio.state.value.positionMillis).isEqualTo(0L)
    assertThat(player.state.value.requestedSeekPositionMillis).isNull()
  }

  @Test
  fun `cold selection preserves completion and replaying the current episode starts at zero`() =
    runTestWithScope { scope ->
      val first = episodes.first()
      val queue = TestQueue(listOf(first))
      val completed =
        requireNotNull(queue.progress(first))
          .copy(position = 50_000.milliseconds, isCompleted = true)
      queue.saveProgress(episode = first, progress = completed)
      val audio = FakeAudioPlayer()
      val player: Player = player(scope = scope, audio = audio, queue = queue)
      runCurrent()
      assertThat(player.state.value.episode).isEqualTo(first)
      assertThat(player.state.value.isPlaying).isFalse()
      assertThat(queue.progress(first)).isEqualTo(completed)

      player.play(first)
      runCurrent()
      assertThat(audio.state.value.positionMillis).isEqualTo(0L)
      audio.publish { it.copy(isReady = true, durationMillis = 60_000L, positionMillis = 50_000L) }
      runCurrent()
      assertThat(queue.progress(first)).isEqualTo(completed)
      player.play(first)
      runCurrent()
      assertThat(audio.state.value.positionMillis).isEqualTo(50_000L)
      assertThat(audio.sources.size).isEqualTo(1)

      audio.finish()
      runCurrent()
      assertThat(queue.episodes.value).isEqualTo(emptyList())
      player.play(first)
      runCurrent()
      assertThat(queue.episodes.value).isEqualTo(listOf(first))
      assertThat(audio.state.value.positionMillis).isEqualTo(0L)
      assertThat(player.state.value.isPlaying).isTrue()
      audio.publish { it.copy(isReady = true, positionMillis = 6_000) }
      runCurrent()
      assertThat(queue.progress(first))
        .isEqualTo(completed.copy(position = 6_000.milliseconds, isCompleted = false))
    }

  @Test
  fun `history waits for confirmed playback when episodes share an audio source`() =
    runTestWithScope { scope ->
      val (first, second) = episodes
      val queue = TestQueue(episodes)
      val history = FakeEpisodeHistoryRepository()
      val audio =
        FakeAudioPlayer().apply {
          completePlay = false
          completeSeek = false
        }
      val player: Player =
        player(
          scope = scope,
          audio = audio,
          queue = queue,
          history = history,
          audioSourceResolver = AudioSourceResolver { "file:///shared.mp3" },
        )
      runCurrent()
      player.play(first)
      runCurrent()
      audio.publish { it.copy(error = "Cannot decode", playWhenReady = false) }
      runCurrent()
      assertThat(history.episodes.value).isEqualTo(emptyList())

      player.play(second)
      audio.publish { it.copy(isPlaying = true) }
      runCurrent()
      assertThat(history.episodes.value).isEqualTo(emptyList())

      audio.publish { it.copy(appliedSeekRequestId = audio.lastSeekRequestId) }
      runCurrent()
      assertThat(history.episodes.value?.single()?.episodeId)
        .isEqualTo(queue.progress(second)?.episodeId)
    }

  @Test
  fun `rapid episode switches keep each played episode in most recent order`() =
    runTestWithScope { scope ->
      val (first, second) = episodes
      val history = FakeEpisodeHistoryRepository()
      val player: Player = player(scope = scope, audio = FakeAudioPlayer(), history = history)
      runCurrent()

      // The transport starts each episode immediately. The collector runs after all three taps.
      player.play(first)
      player.play(second)
      player.play(first)
      runCurrent()

      assertThat(history.episodes.value?.map { it.snapshot }).isEqualTo(listOf(first, second))
    }

  @Test
  fun `history retains buffered starts confirmed immediately before a switch or pause`() =
    runTestWithScope { scope ->
      val (first, second) = episodes
      val history = FakeEpisodeHistoryRepository()
      val audio = FakeAudioPlayer().apply { completePlay = false }
      val player: Player = player(scope = scope, audio = audio, history = history)
      runCurrent()

      player.play(first)
      runCurrent()
      audio.publish { it.copy(isPlaying = true) }
      player.play(second)
      runCurrent()
      assertThat(history.episodes.value?.map { it.snapshot }).isEqualTo(listOf(first))

      audio.publish { it.copy(isPlaying = true) }
      player.togglePlayback()
      runCurrent()
      assertThat(history.episodes.value?.map { it.snapshot }).isEqualTo(listOf(second, first))
    }

  @Test
  fun `a quick pause and unsuccessful resume keep a removed episode out of history`() =
    runTestWithScope { scope ->
      val history = FakeEpisodeHistoryRepository()
      val audio = FakeAudioPlayer()
      val player: Player = player(scope = scope, audio = audio, history = history)
      runCurrent()
      player.play(episodes.first())
      runCurrent()
      history.remove(requireNotNull(history.episodes.value).single().episodeId)

      // The public state can still show the previous play until the paused transport reports back.
      audio.completePlay = false
      player.togglePlayback()
      player.togglePlayback()
      runCurrent()
      assertThat(player.state.value.playWhenReady).isTrue()
      assertThat(player.state.value.isPlaying).isFalse()
      assertThat(history.episodes.value).isEqualTo(emptyList())

      audio.publish { it.copy(error = "Could not resume", playWhenReady = false) }
      runCurrent()
      assertThat(history.episodes.value).isEqualTo(emptyList())
    }

  @Test
  fun `a queued pause and failed resume cannot record the previous playback again`() =
    runTestWithScope { scope ->
      val history = FakeEpisodeHistoryRepository()
      val audio = FakeAudioPlayer()
      val player: Player = player(scope = scope, audio = audio, history = history)
      runCurrent()
      player.play(episodes.first())
      runCurrent()
      history.remove(requireNotNull(history.episodes.value).single().episodeId)

      // Desktop processes transport commands asynchronously. Both taps can see the old snapshot.
      audio.deferPlaybackCommands = true
      player.togglePlayback()
      player.togglePlayback()
      runCurrent()
      assertThat(history.episodes.value).isEqualTo(emptyList())

      audio.publish {
        it.copy(isPlaying = false, playWhenReady = false, error = "Could not resume")
      }
      runCurrent()
      assertThat(player.state.value.error).isEqualTo("Could not resume")
      assertThat(history.episodes.value).isEqualTo(emptyList())
    }

  @Test
  fun `a removed episode stays out of history until the listener resumes it`() =
    runTestWithScope { scope ->
      val queue = TestQueue(episodes)
      val history = FakeEpisodeHistoryRepository()
      val audio = FakeAudioPlayer()
      val player: Player = player(scope = scope, audio = audio, queue = queue, history = history)
      runCurrent()
      player.togglePlayback()
      runCurrent()
      val id = requireNotNull(queue.progress(episodes.first())).episodeId
      assertThat(history.episodes.value?.single()?.episodeId).isEqualTo(id)
      history.remove(id)

      player.play(episodes.first())
      audio.publish { it.copy(positionMillis = 1_000) }
      runCurrent()
      assertThat(history.episodes.value).isEqualTo(emptyList())

      audio.publish { it.copy(positionMillis = 6_000, isPlaying = false, isReady = true) }
      runCurrent()
      player.seekTo(10_000)
      audio.publish { it.copy(isPlaying = true) }
      runCurrent()
      audio.publisherChanged()
      runCurrent()
      assertThat(player.state.value.isPlaying).isTrue()
      assertThat(history.episodes.value).isEqualTo(emptyList())

      player.togglePlayback()
      runCurrent()
      player.togglePlayback()
      runCurrent()
      assertThat(history.episodes.value?.single()?.episodeId).isEqualTo(id)
    }

  @Test
  fun `playback checkpoints every five seconds and saves the final position on pause`() =
    runTestWithScope { scope ->
      val first = episodes.first()
      val queue = TestQueue(episodes)
      val audio = FakeAudioPlayer()
      val player: Player = player(scope = scope, audio = audio, queue = queue)
      runCurrent()
      player.togglePlayback()
      runCurrent()

      audio.publish { it.copy(isReady = true, positionMillis = 5_400) }
      runCurrent()
      assertThat(queue.progress(first)?.position).isEqualTo(5_400.milliseconds)
      audio.publish { it.copy(positionMillis = 8_200) }
      runCurrent()
      assertThat(queue.progress(first)?.position).isEqualTo(5_400.milliseconds)
      audio.publish { it.copy(positionMillis = 10_500) }
      runCurrent()
      assertThat(queue.progress(first)?.position).isEqualTo(10_500.milliseconds)
      audio.publish { it.copy(positionMillis = 10_750) }
      runCurrent()
      player.togglePlayback()
      runCurrent()
      assertThat(queue.progress(first))
        .isEqualTo(
          EpisodeProgress(
            episodeId = LocalEpisodeId(1),
            position = 10_750.milliseconds,
            isCompleted = false,
          ),
        )
    }

  @Test
  fun `switching away and back resumes each episode independently`() = runTestWithScope { scope ->
    val (first, second) = episodes
    val queue = TestQueue(episodes)
    val audio = FakeAudioPlayer()
    val preferences = FakePlaybackPreferences().apply { setRewindOnResumeSeconds(5) }
    val player =
      player(scope = scope, audio = audio, queue = queue, playbackPreferences = preferences)
    runCurrent()
    player.play(first)
    runCurrent()
    audio.publish { it.copy(isReady = true, positionMillis = 2_350) }
    runCurrent()

    player.play(second)
    runCurrent()
    assertThat(player.state.value.positionMillis).isEqualTo(0L)
    audio.publish { it.copy(isReady = true, positionMillis = 1_140) }
    runCurrent()

    player.play(first)
    runCurrent()
    assertThat(audio.state.value.positionMillis).isEqualTo(2_350L)
    assertThat(queue.progress(second)?.position).isEqualTo(1_140.milliseconds)

    advanceTimeBy(5.minutes)
    player.play(second)
    runCurrent()
    assertThat(audio.state.value.positionMillis).isEqualTo(0L)
  }

  @Test
  fun `switching away and back before the recorder runs keeps playing and paused positions`() =
    runTestWithScope { scope ->
      val (first, second) = episodes
      val audio = FakeAudioPlayer()
      val player: Player = player(scope = scope, audio = audio)
      runCurrent()
      player.play(first)
      runCurrent()

      audio.publish { it.copy(isReady = true, positionMillis = 2_350L) }
      player.play(second)
      player.play(first)
      runCurrent()

      assertThat(player.state.value.positionMillis).isEqualTo(2_350L)

      audio.publish { it.copy(isReady = true, positionMillis = 3_700L) }
      player.togglePlayback()
      player.play(second)
      player.play(first)
      runCurrent()

      assertThat(player.state.value.positionMillis).isEqualTo(3_700L)
    }

  @Test
  fun `removing a briefly played episode keeps its last confirmed position`() =
    runTestWithScope { scope ->
      val (_, second, third) = episodes
      val queue = TestQueue(episodes)
      val audio = FakeAudioPlayer()
      val player: Player = player(scope = scope, audio = audio, queue = queue)
      runCurrent()

      player.play(second)
      audio.publish { it.copy(isReady = true, positionMillis = 2_350L) }
      player.play(third)
      queue.remove(second)
      runCurrent()

      queue.save(second)
      runCurrent()
      assertThat(queue.progress(second)?.position).isEqualTo(2_350.milliseconds)
    }

  @Test
  fun `an episode switch keeps outgoing transport ticks out of the next episode`() =
    runTestWithScope { scope ->
      val (first, second) = episodes
      val queue = TestQueue(episodes)
      val audio = FakeAudioPlayer()
      val player: Player = player(scope = scope, audio = audio, queue = queue)
      runCurrent()
      player.play(first)
      runCurrent()

      audio.publish { it.copy(isReady = true, positionMillis = 8_000L) }
      runCurrent()
      audio.publish { it.copy(positionMillis = 25_000L) }
      player.play(second)
      runCurrent()

      assertThat(player.state.value.episode).isEqualTo(second)
      assertThat(player.state.value.positionMillis).isEqualTo(0L)
      assertThat(queue.progress(second)?.position).isEqualTo(Duration.ZERO)
    }

  @Test
  fun `refreshing metadata for the same key updates the queue without restarting playback`() =
    runTestWithScope { scope ->
      val first = episodes.first()
      val refreshed = first.copy(episode = first.episode.copy(title = "Updated title"))
      val queue = TestQueue(episodes)
      val audio = FakeAudioPlayer()
      val player: Player = player(scope = scope, audio = audio, queue = queue)
      runCurrent()
      player.play(first)
      runCurrent()

      queue.refresh(previous = first, replacement = refreshed)
      runCurrent()

      assertThat(player.state.value.episode).isEqualTo(refreshed)
      assertThat(player.state.value.queuedEpisodes.first()).isEqualTo(refreshed)
      assertThat(audio.sources).isEqualTo(listOf(first.episode.enclosure.url))
    }

  @Test
  fun `a feed refresh can replace the source episode ID during playback`() =
    runTestWithScope { scope ->
      val first = episodes.first()
      val refreshed = first.copy(episode = first.episode.copy(id = "new-guid"))
      val queue = TestQueue(episodes)
      val audio = FakeAudioPlayer()
      val player: Player = player(scope = scope, audio = audio, queue = queue)
      runCurrent()
      player.play(first)
      runCurrent()
      audio.publish { it.copy(isReady = true, positionMillis = 7_000) }
      runCurrent()

      queue.refresh(previous = first, replacement = refreshed)
      runCurrent()
      assertThat(player.state.value.episode).isEqualTo(refreshed)
      assertThat(audio.sources).isEqualTo(listOf(first.episode.enclosure.url))
      audio.publish { it.copy(positionMillis = 8_500) }
      runCurrent()
      player.togglePlayback()
      runCurrent()
      assertThat(queue.progress(refreshed)?.position).isEqualTo(8_500.milliseconds)
    }

  @Test
  fun `moving the displayed episode before playback keeps it selected and paused`() =
    runTestWithScope { scope ->
      val audio = FakeAudioPlayer()
      val queue = TestQueue(episodes)
      val player: Player = player(scope = scope, audio = audio, queue = queue)
      runCurrent()
      val (first, second, third) = episodes
      val reordered = listOf(second, first, third)
      queue.publish(reordered)
      runCurrent()

      assertThat(player.state.value.queuedEpisodes).isEqualTo(reordered)
      assertThat(player.state.value.episode).isEqualTo(first)
      assertThat(player.state.value.isPlaying).isFalse()
      assertThat(audio.sources.isEmpty()).isTrue()
      player.togglePlayback()
      runCurrent()
      assertThat(audio.sources.single()).isEqualTo(first.episode.enclosure.url)
    }

  @Test
  fun `moving the playing episode preserves its position and follows the new queue order`() =
    runTestWithScope { scope ->
      val audio = FakeAudioPlayer()
      val queue = TestQueue()
      val player: Player = player(scope = scope, audio = audio, queue = queue)
      val (first, second, third) = (1..3).map { episode(it) }

      queue.publish(listOf(first, second, third))
      runCurrent()
      assertThat(player.state.value.episode).isEqualTo(first)
      assertThat(player.state.value.isPlaying).isFalse()
      assertThat(audio.sources.isEmpty()).isTrue()

      player.togglePlayback()
      runCurrent()
      audio.publish { it.copy(isReady = true, positionMillis = 12_345) }
      runCurrent()
      val reordered = listOf(second, first, third)
      queue.publish(reordered)
      runCurrent()
      assertThat(player.state.value.episode).isEqualTo(first)
      assertThat(player.state.value.queuedEpisodes).isEqualTo(reordered)
      assertThat(player.state.value.positionMillis).isEqualTo(12_345L)
      assertThat(player.state.value.isPlaying).isTrue()
      assertThat(audio.sources).isEqualTo(listOf(first.episode.enclosure.url))
      assertThat(audio.seekCount).isEqualTo(0)

      // Swap the other rows while the current episode keeps playing.
      val finalOrder = listOf(third, first, second)
      queue.publish(finalOrder)
      runCurrent()
      assertThat(player.state.value.queuedEpisodes).isEqualTo(finalOrder)
      audio.finish()
      runCurrent()
      assertThat(player.state.value.episode).isEqualTo(second)
      assertThat(player.state.value.queuedEpisodes).isEqualTo(listOf(third, second))
      assertThat(player.state.value.isPlaying).isTrue()
    }

  @Test
  fun `audio progress and errors drive observable state without inventing elapsed time`() =
    runTestWithScope { scope ->
      val audio = FakeAudioPlayer()
      val player: Player = player(scope, audio)
      runCurrent()
      player.togglePlayback()
      runCurrent()
      audio.publish { it.copy(isReady = true, durationMillis = 60_000, positionMillis = 12_345) }
      runCurrent()
      assertThat(player.state.value.positionMillis).isEqualTo(12_345L)
      assertThat(player.state.value.durationMillis).isEqualTo(60_000L)
      assertThat(player.state.value.isPlaying).isTrue()

      player.togglePlayback()
      runCurrent()
      assertThat(player.state.value.isPlaying).isFalse()
      assertThat(player.state.value.positionMillis).isEqualTo(12_345L)

      audio.publish { it.copy(error = "Cannot decode", isPlaying = false) }
      runCurrent()
      assertThat(player.state.value.error).isEqualTo("Cannot decode")
      assertThat(audio.sources.size).isEqualTo(1)
    }

  @Test
  fun `the media estimate replaces the feed duration and keeps reached audio seekable`() =
    runTestWithScope { scope ->
      val first = episode(number = 1, duration = 60_000.milliseconds)
      val second = episode(number = 2, duration = 45_000.milliseconds)
      val audio = FakeAudioPlayer()
      val queue = TestQueue(listOf(first, second))
      val player: Player = player(scope = scope, audio = audio, queue = queue)
      runCurrent()
      assertThat(player.state.value.durationMillis).isEqualTo(60_000L)
      assertThat(player.state.value.isDurationEstimated).isTrue()
      player.play(first)
      runCurrent()
      audio.publish { it.copy(isReady = true, estimatedDurationMillis = 65_000) }
      runCurrent()
      assertThat(player.state.value.durationMillis).isEqualTo(65_000L)
      assertThat(player.state.value.isDurationEstimated).isTrue()

      audio.publish { it.copy(positionMillis = 55_000, estimatedDurationMillis = 52_000) }
      runCurrent()
      assertThat(player.state.value.durationMillis).isEqualTo(60_000L)
      audio.publish { it.copy(positionMillis = 61_000, estimatedDurationMillis = 65_000) }
      runCurrent()
      assertThat(player.state.value.durationMillis).isEqualTo(65_000L)
      assertThat(queue.progress(first)?.isCompleted).isEqualTo(false)
      player.seekTo(68_000)
      runCurrent()
      assertThat(player.state.value.durationMillis).isEqualTo(0L)
      assertThat(player.state.value.isDurationEstimated).isFalse()
      assertThat(player.state.value.seekablePositionMillis).isEqualTo(68_000L)
      assertThat(player.state.value.isComplete).isFalse()

      player.seekTo(98_000)
      runCurrent()
      assertThat(player.state.value.positionMillis).isEqualTo(98_000L)
      player.seekTo(50_000)
      runCurrent()
      assertThat(player.state.value.positionMillis).isEqualTo(50_000L)
      assertThat(player.state.value.durationMillis).isEqualTo(0L)
      assertThat(player.state.value.seekablePositionMillis).isEqualTo(98_000L)

      audio.publish { it.copy(durationMillis = 105_000, estimatedDurationMillis = 115_000) }
      runCurrent()
      assertThat(player.state.value.durationMillis).isEqualTo(105_000L)
      assertThat(player.state.value.isDurationEstimated).isFalse()
      audio.publish { it.copy(durationMillis = 0) }
      runCurrent()
      player.seekTo(110_000)
      runCurrent()
      assertThat(player.state.value.positionMillis).isEqualTo(105_000L)
      assertThat(player.state.value.durationMillis).isEqualTo(105_000L)
      player.play(second)
      runCurrent()
      assertThat(player.state.value.durationMillis).isEqualTo(45_000L)
      assertThat(player.state.value.isDurationEstimated).isTrue()
    }

  @Test
  fun `decoded frames can disprove a feed estimate before the playhead reaches it`() =
    runTestWithScope { scope ->
      val episode = episode(number = 1, duration = 60_000.milliseconds)
      val audio = FakeAudioPlayer()
      val queue = TestQueue(listOf(episode))
      val player: Player = player(scope = scope, audio = audio, queue = queue)
      runCurrent()
      player.play(episode)
      runCurrent()

      // A streaming decoder can acknowledge a seek before it reaches the requested audio.
      audio.publish {
        it.copy(isReady = true, positionMillis = 65_000, decodedThroughMillis = 55_000)
      }
      runCurrent()
      assertThat(player.state.value.seekablePositionMillis).isEqualTo(55_000L)
      assertThat(player.state.value.durationMillis).isEqualTo(60_000L)
      assertThat(queue.progress(episode)?.position).isEqualTo(Duration.ZERO)

      audio.publish { it.copy(positionMillis = 59_000, decodedThroughMillis = 62_000) }
      runCurrent()
      assertThat(player.state.value.durationMillis).isEqualTo(0L)
      assertThat(player.state.value.seekablePositionMillis).isEqualTo(62_000L)
      assertThat(queue.progress(episode)?.position).isEqualTo(59_000.milliseconds)
    }

  @Test
  fun `a publisher change restarts the current episode once with a fresh source`() =
    runTestWithScope { scope ->
      val audio = FakeAudioPlayer()
      val preferences = FakePlaybackPreferences().apply { setRewindOnResumeSeconds(10) }
      val player = player(scope = scope, audio = audio, playbackPreferences = preferences)
      val episode = episodes[1]
      val source = episode.episode.enclosure.url
      runCurrent()
      player.play(episode)
      player.setSpeed(1.5f)
      runCurrent()
      audio.publish { it.copy(isReady = true, positionMillis = 60_000L) }
      runCurrent()

      audio.publisherChanged()
      runCurrent()

      val restarted = player.state.value
      assertThat(audio.sources).isEqualTo(listOf(source, source))
      assertThat(restarted.episode).isEqualTo(episode)
      assertThat(restarted.queuedEpisodes).isEqualTo(episodes)
      assertThat(restarted.positionMillis).isEqualTo(60_000L)
      assertThat(restarted.isPlaying).isTrue()
      assertThat(restarted.error).isNull()
      assertThat(audio.playbackSpeed).isEqualTo(1.5f)

      audio.publisherChanged()
      runCurrent()

      assertThat(audio.sources).isEqualTo(listOf(source, source))
      assertThat(player.state.value.error).isEqualTo("The publisher replaced the audio.")
      assertThat(player.state.value.playWhenReady).isFalse()

      player.togglePlayback()
      runCurrent()
      assertThat(audio.sources).isEqualTo(listOf(source, source, source))
      assertThat(player.state.value.isPlaying).isTrue()
      assertThat(player.state.value.positionMillis).isEqualTo(60_000L)
    }

  @Test
  fun `a fresh source retry keeps the playhead during a feed refresh`() =
    runTestWithScope { scope ->
      val episode = episodes.first()
      val refreshed = episode.copy(episode = episode.episode.copy(id = "new-guid"))
      val queue = TestQueue(episodes)
      val audio = FakeAudioPlayer()
      val player: Player = player(scope = scope, audio = audio, queue = queue)
      runCurrent()
      player.play(episode)
      runCurrent()
      audio.publish { it.copy(isReady = true, positionMillis = 2_350L) }
      runCurrent()
      assertThat(queue.progress(episode)?.position).isEqualTo(Duration.ZERO)

      // Queue the retry before the player receives the episode's new feed ID.
      audio.publisherChanged()
      queue.refresh(previous = episode, replacement = refreshed)
      assertThat(queue.progress(episode)).isNull()
      runCurrent()

      val source = episode.episode.enclosure.url
      assertThat(audio.sources).isEqualTo(listOf(source, source))
      assertThat(player.state.value.episode).isEqualTo(refreshed)
      assertThat(audio.state.value.positionMillis).isEqualTo(2_350L)
    }

  @Test
  fun `a publisher change after pausing waits for an explicit retry`() = runTestWithScope { scope ->
    val audio = FakeAudioPlayer()
    val player: Player = player(scope = scope, audio = audio)
    runCurrent()
    player.togglePlayback()
    runCurrent()
    player.togglePlayback()
    audio.publisherChanged(error = null)
    runCurrent()

    assertThat(audio.sources.size).isEqualTo(1)
    assertThat(player.state.value.isPlaying).isFalse()
    assertThat(player.state.value.error).isEqualTo("The episode changed during playback.")
  }

  @Test
  fun `entering the final fifteen seconds saves completion and an applied rewind clears it`() =
    runTestWithScope { scope ->
      val first = episodes.first()
      val queue = TestQueue(episodes)
      val initial = requireNotNull(queue.progress(first))
      val audio = FakeAudioPlayer().apply { completeSeek = false }
      val player: Player = player(scope = scope, audio = audio, queue = queue)
      runCurrent()
      player.play(first)
      runCurrent()

      audio.publish { it.copy(isReady = true, durationMillis = 60_000L, positionMillis = 44_999L) }
      runCurrent()
      assertThat(queue.progress(first)).isEqualTo(initial.copy(position = 44_999.milliseconds))
      audio.publish { it.copy(positionMillis = 45_000L) }
      runCurrent()
      val completed = initial.copy(position = 45_000.milliseconds, isCompleted = true)
      assertThat(queue.progress(first)).isEqualTo(completed)
      assertThat(player.state.value.isPlaying).isTrue()

      player.togglePlayback()
      runCurrent()
      player.seekTo(44_999L)
      runCurrent()
      assertThat(queue.progress(first)).isEqualTo(completed)
      audio.publish {
        it.copy(positionMillis = 44_999L, appliedSeekRequestId = audio.lastSeekRequestId)
      }
      runCurrent()
      assertThat(queue.progress(first)).isEqualTo(initial.copy(position = 44_999.milliseconds))
      assertThat(player.state.value.isPlaying).isFalse()
    }

  @Test
  fun `updates report the final position before selecting the next episode`() =
    runTestWithScope { scope ->
      val (first, second) = episodes
      val audio = FakeAudioPlayer()
      val player: Player = player(scope = scope, audio = audio)
      runCurrent()
      player.play(first)
      audio.publish { it.copy(isReady = true, durationMillis = 60_000L) }
      runCurrent()

      player.updates.test {
        assertThat(awaitItem().episode).isEqualTo(first)
        audio.finish()
        runCurrent()

        val completed = awaitItem()
        assertThat(completed.episode).isEqualTo(first)
        assertThat(completed.isComplete).isTrue()
        assertThat(completed.positionMillis).isEqualTo(60_000L)
        assertThat(awaitItem().episode).isEqualTo(second)
        assertThat(awaitItem()).isEqualTo(player.state.value)
      }
    }

  @Test
  fun `pause at the end removes the finished row without starting the next one`() =
    runTestWithScope { scope ->
      val (first, second, third) = episodes
      val queue = TestQueue(episodes)
      val audio = FakeAudioPlayer()
      val player = player(scope = scope, audio = audio, queue = queue)
      runCurrent()
      player.setPauseAtEndOfEpisode(true)
      player.play(first)
      runCurrent()
      player.pause()
      player.togglePlayback()
      audio.finish()
      runCurrent()
      assertThat(queue.lastRemoval).isEqualTo(QueueRepository.RemovalReason.PLAYBACK_FINISHED)
      assertThat(queue.episodes.value).isEqualTo(listOf(second, third))
      assertThat(player.state.value.episode).isEqualTo(second)
      assertThat(player.state.value.playWhenReady).isFalse()
      assertThat(audio.sources).isEqualTo(listOf(first.episode.enclosure.url))

      player.togglePlayback()
      audio.finish()
      runCurrent()
      assertThat(player.state.value.episode).isEqualTo(third)
      assertThat(player.state.value.isPlaying).isTrue()
    }

  @Test
  fun `switching episodes clears the end pause even when returning immediately`() =
    runTestWithScope { scope ->
      val (first, second) = episodes
      val audio = FakeAudioPlayer()
      val player = player(scope = scope, audio = audio)
      runCurrent()
      player.setPauseAtEndOfEpisode(true)
      player.play(second)
      player.play(first)
      audio.finish()
      runCurrent()
      assertThat(player.state.value.episode).isEqualTo(second)
      assertThat(player.state.value.isPlaying).isTrue()
    }

  @Test
  fun `finishing the last row wraps to the first and keeps the completed checkpoint`() =
    runTestWithScope { scope ->
      val (first, second, third) = episodes
      val queue = TestQueue(episodes)
      val initial = requireNotNull(queue.progress(third))
      val audio = FakeAudioPlayer()
      val player: Player = player(scope = scope, audio = audio, queue = queue)
      runCurrent()
      player.play(third)
      runCurrent()
      assertThat(player.state.value.episode).isEqualTo(third)
      audio.publish { it.copy(isReady = true, durationMillis = 60_000L) }
      audio.finish()
      runCurrent()
      assertThat(queue.episodes.value).isEqualTo(listOf(first, second))
      assertThat(player.state.value.episode).isEqualTo(first)
      assertThat(player.state.value.isPlaying).isTrue()
      audio.finish()
      runCurrent()
      assertThat(player.state.value.episode).isEqualTo(second)
      audio.finish()
      runCurrent()
      assertThat(player.state.value.isComplete).isTrue()

      queue.save(third)
      runCurrent()
      assertThat(queue.progress(third))
        .isEqualTo(initial.copy(position = 60_000.milliseconds, isCompleted = true))
      assertThat(player.state.value.episode).isEqualTo(third)
      assertThat(player.state.value.isPlaying).isFalse()
    }

  @Test
  fun `starting in the middle plays the next row and wraps while removals are pending`() =
    runTestWithScope { scope ->
      val (first, second, third) = episodes
      val writes = mutableListOf<() -> Unit>()
      val queue = TestQueue(episodes).apply { submitWrite = { writes += it } }
      val audio = FakeAudioPlayer()
      val player: Player = player(scope = scope, audio = audio, queue = queue)
      runCurrent()
      player.play(second)
      runCurrent()
      assertThat(player.state.value.episode).isEqualTo(second)

      audio.finish()
      runCurrent()
      assertThat(player.state.value.episode).isEqualTo(third)
      assertThat(player.state.value.queuedEpisodes).isEqualTo(listOf(first, third))
      assertThat(player.state.value.isPlaying).isTrue()
      audio.finish()
      runCurrent()
      assertThat(player.state.value.episode).isEqualTo(first)
      assertThat(player.state.value.queuedEpisodes).isEqualTo(listOf(first))

      // The first update still contains the third episode, which also finished.
      writes.removeAt(0).invoke()
      runCurrent()
      assertThat(player.state.value.queuedEpisodes).isEqualTo(listOf(first))
      audio.finish()
      runCurrent()
      assertThat(player.state.value.episode).isNull()
      writes.forEach { it() }
      runCurrent()
      assertThat(queue.episodes.value).isEqualTo(emptyList())
      assertThat(audio.sources)
        .isEqualTo(listOf(second, third, first).map { it.episode.enclosure.url })
    }

  @Test
  fun `replaying an episode while its removal is pending starts it from the beginning`() =
    runTestWithScope { scope ->
      val episode = episodes.first()
      val writes = mutableListOf<() -> Unit>()
      val queue = TestQueue(listOf(episode)).apply { submitWrite = { writes += it } }
      val audio = FakeAudioPlayer()
      val player: Player = player(scope = scope, audio = audio, queue = queue)
      runCurrent()
      player.togglePlayback()
      runCurrent()
      audio.publish { it.copy(isReady = true, durationMillis = 60_000L) }
      audio.finish()
      runCurrent()
      player.play(episode)

      // Storage can finish all pending writes before it publishes the next queue snapshot.
      queue.submitWrite = { it() }
      writes.forEach { it() }
      runCurrent()
      assertThat(queue.episodes.value).isEqualTo(listOf(episode))
      assertThat(player.state.value.episode).isEqualTo(episode)
      assertThat(player.state.value.positionMillis).isEqualTo(0L)
      assertThat(player.state.value.isPlaying).isTrue()
    }

  @Test
  fun `a short episode becomes complete when its duration becomes known during playback`() =
    runTestWithScope { scope ->
      val first = episodes.first()
      val queue = TestQueue(episodes)
      val audio = FakeAudioPlayer()
      val player: Player = player(scope = scope, audio = audio, queue = queue)
      runCurrent()
      player.play(first)
      runCurrent()

      audio.publish { it.copy(isReady = true, positionMillis = 5_000L) }
      runCurrent()
      val checkpoint = requireNotNull(queue.progress(first))
      assertThat(checkpoint.position).isEqualTo(5_000.milliseconds)
      assertThat(checkpoint.isCompleted).isFalse()

      audio.publish { it.copy(durationMillis = 12_000L) }
      runCurrent()
      assertThat(queue.progress(first)).isEqualTo(checkpoint.copy(isCompleted = true))
    }

  @Test
  fun `playback removes each episode and stops on an empty queue`() = runTestWithScope { scope ->
    val audio = FakeAudioPlayer()
    val queue = TestQueue(episodes)
    val ids = episodes.map { requireNotNull(queue.progress(it)).episodeId }
    val history = FakeEpisodeHistoryRepository()
    val player: Player =
      player(
        scope = scope,
        audio = audio,
        queue = queue,
        history = history,
        playbackPreferences = FakePlaybackPreferences(initialSpeed = 1.5f),
      )
    runCurrent()
    player.togglePlayback()
    runCurrent()
    val firstSource = audio.state.value.source
    for (index in 1..episodes.lastIndex) {
      val episode = episodes[index]
      audio.publish { it.copy(isReady = true, durationMillis = 60_000, positionMillis = 59_000) }
      runCurrent()
      audio.finish()
      runCurrent()
      assertThat(queue.episodes.value).isEqualTo(episodes.drop(index))
      assertThat(player.state.value.queuedEpisodes).isEqualTo(episodes.drop(index))
      assertThat(player.state.value.episode).isEqualTo(episode)
      assertThat(audio.sources.last()).isEqualTo(episode.episode.enclosure.url)
      assertThat(player.state.value.speed).isEqualTo(1.5f)
      assertThat(audio.playbackSpeed).isEqualTo(1.5f)
      assertThat(player.state.value.isPlaying).isTrue()
    }
    val current = audio.state.value
    audio.publish { it.copy(source = firstSource, hasEnded = true) }
    runCurrent()
    assertThat(player.state.value.episode).isEqualTo(episodes.last())
    audio.publish { current }
    audio.finish()
    runCurrent()
    assertThat(queue.episodes.value).isEqualTo(emptyList())
    assertThat(player.state.value.queuedEpisodes).isEqualTo(emptyList())
    assertThat(player.state.value.episode).isNull()
    assertThat(player.state.value.isComplete).isTrue()
    assertThat(player.state.value.isPlaying).isFalse()
    assertThat(audio.state.value.source).isNull()
    assertThat(history.episodes.value?.map { it.episodeId }).isEqualTo(ids.reversed())
    player.togglePlayback()
    runCurrent()
    assertThat(audio.sources.size).isEqualTo(episodes.size)
  }

  @Test
  fun `show overrides follow their episodes through the queue and reset to the live default`() =
    runTestWithScope { scope ->
      val audio = FakeAudioPlayer()
      val preferences: PlaybackPreferences = FakePlaybackPreferences()
      val (first, second, third) = episodes
      val otherShow = third.copy(feedUrl = "https://example.org/other-feed.xml")
      val player: Player =
        player(
          scope = scope,
          audio = audio,
          queue = TestQueue(listOf(first, otherShow, second)),
          playbackPreferences = preferences,
        )
      runCurrent()
      player.togglePlayback()
      preferences.setDefaultSpeed(0.5f)
      runCurrent()
      assertThat(audio.playbackSpeed).isEqualTo(0.5f)

      // Pin the same numeric rate so later default changes only affect the other show.
      player.setSpeed(0.5f)
      preferences.setDefaultSpeed(1.7f)
      preferences.setSkipIntervalSeconds(30)
      runCurrent()
      assertThat(player.state.value.skipIntervalSeconds).isEqualTo(30)
      assertThat(player.state.value.useDefaultSpeed).isFalse()
      assertThat(audio.playbackSpeed).isEqualTo(0.5f)
      audio.finish()
      runCurrent()
      assertThat(player.state.value.episode).isEqualTo(otherShow)
      assertThat(player.state.value.skipIntervalSeconds).isEqualTo(30)
      assertThat(player.state.value.useDefaultSpeed).isTrue()
      assertThat(audio.playbackSpeed).isEqualTo(1.7f)
      player.setSpeed(1.46f)
      audio.finish()
      runCurrent()
      assertThat(player.state.value.episode).isEqualTo(second)
      assertThat(audio.playbackSpeed).isEqualTo(0.5f)

      player.useDefaultSpeed()
      assertThat(player.state.value.useDefaultSpeed).isTrue()
      assertThat(audio.playbackSpeed).isEqualTo(1.7f)
      preferences.setDefaultSpeed(1.2f)
      runCurrent()
      assertThat(audio.playbackSpeed).isEqualTo(1.2f)
      player.play(otherShow)
      runCurrent()
      assertThat(player.state.value.useDefaultSpeed).isFalse()
      assertThat(audio.playbackSpeed).isEqualTo(1.5f)
    }

  @Test
  fun `seeks are clamped and nonfinite speeds are ignored`() = runTestWithScope { scope ->
    val audio = FakeAudioPlayer()
    val player: Player = player(scope, audio)
    runCurrent()
    player.seekTo(100)
    assertThat(audio.seekCount).isEqualTo(0)
    player.togglePlayback()
    runCurrent()
    audio.publish { it.copy(isReady = true, durationMillis = 40_000) }
    runCurrent()
    player.seekTo(-1)
    assertThat(audio.state.value.positionMillis).isEqualTo(0L)
    player.seekTo(Long.MAX_VALUE)
    assertThat(audio.state.value.positionMillis).isEqualTo(40_000L)
    player.setSpeed(Float.NaN)
    player.setSpeed(Float.POSITIVE_INFINITY)
    assertThat(player.state.value.speed).isEqualTo(1f)
    player.setSpeed(3f)
    assertThat(audio.playbackSpeed).isEqualTo(2f)
    player.setSpeed(0f)
    assertThat(audio.playbackSpeed).isEqualTo(0.5f)
  }

  @Test
  fun `the latest seek during preparation applies once at the reported duration`() =
    runTestWithScope { scope ->
      val audio = FakeAudioPlayer().apply { completePlay = false }
      val queue = TestQueue(listOf(episode(number = 1, duration = 50_000.milliseconds)))
      val player: Player = player(scope = scope, audio = audio, queue = queue)
      runCurrent()
      player.togglePlayback()
      runCurrent()

      player.seekTo(5_000)
      player.seekTo(60_000)
      assertThat(player.state.value.requestedSeekPositionMillis).isEqualTo(60_000L)
      player.togglePlayback()
      assertThat(audio.seekCount).isEqualTo(0)

      audio.publish { it.copy(isReady = true, durationMillis = 40_000) }
      runCurrent()
      assertThat(player.state.value.durationMillis).isEqualTo(40_000L)
      assertThat(player.state.value.positionMillis).isEqualTo(40_000L)
      assertThat(player.state.value.requestedSeekPositionMillis).isNull()
      assertThat(player.state.value.playWhenReady).isFalse()
      assertThat(audio.seekCount).isEqualTo(1)

      audio.publish { it.copy(positionMillis = 39_000) }
      runCurrent()
      assertThat(player.state.value.positionMillis).isEqualTo(39_000L)
      assertThat(audio.seekCount).isEqualTo(1)
    }

  @Test
  fun `seek target remains visible until the transport applies the latest request`() =
    runTestWithScope { scope ->
      val audio = FakeAudioPlayer().apply { completeSeek = false }
      val first = episodes.first()
      val queue = TestQueue(episodes)
      val player: Player = player(scope = scope, audio = audio, queue = queue)
      runCurrent()
      player.togglePlayback()
      runCurrent()
      audio.publish { it.copy(isReady = true, positionMillis = 15_000L, durationMillis = 90_000L) }
      runCurrent()
      assertThat(queue.progress(first)?.position).isEqualTo(15_000.milliseconds)

      player.seekTo(60_000L)
      val earlierRequest = audio.lastSeekRequestId
      assertThat(player.state.value.seekRequestId).isEqualTo(earlierRequest)
      audio.publish { it.copy(isPlaying = false, positionMillis = 15_500L) }
      runCurrent()
      assertThat(player.state.value.requestedSeekPositionMillis).isEqualTo(60_000L)
      assertThat(player.state.value.positionMillis).isEqualTo(15_500L)

      player.seekTo(10_000L)
      assertThat(audio.seekCount).isEqualTo(2)
      val latestRequest = audio.lastSeekRequestId
      assertThat(player.state.value.seekRequestId).isEqualTo(latestRequest)
      audio.publish {
        it.copy(
          positionMillis = 90_000L,
          hasEnded = true,
          appliedSeekRequestId = earlierRequest,
        )
      }
      runCurrent()
      assertThat(player.state.value.requestedSeekPositionMillis).isEqualTo(10_000L)
      assertThat(player.state.value.episode).isEqualTo(first)
      assertThat(queue.progress(first))
        .isEqualTo(
          EpisodeProgress(
            episodeId = LocalEpisodeId(1),
            position = 15_000.milliseconds,
            isCompleted = false,
          ),
        )

      audio.publish {
        it.copy(
          positionMillis = 9_900L,
          hasEnded = false,
          appliedSeekRequestId = latestRequest,
        )
      }
      runCurrent()
      assertThat(player.state.value.requestedSeekPositionMillis).isNull()
      assertThat(player.state.value.seekRequestId).isEqualTo(latestRequest)
      assertThat(player.state.value.positionMillis).isEqualTo(9_900L)
      assertThat(queue.progress(first)?.position).isEqualTo(9_900.milliseconds)
    }

  @Test
  fun `switching episodes discards a pending seek`() = runTestWithScope { scope ->
    val audio = FakeAudioPlayer()
    val player: Player = player(scope = scope, audio = audio)
    val (first, second) = episodes
    runCurrent()
    player.play(first)
    runCurrent()

    player.seekTo(30_000)
    player.play(second)
    audio.publish { it.copy(isReady = true, durationMillis = 40_000) }
    runCurrent()

    assertThat(player.state.value.episode).isEqualTo(second)
    assertThat(player.state.value.positionMillis).isEqualTo(0L)
    assertThat(player.state.value.requestedSeekPositionMillis).isNull()
    assertThat(audio.seekCount).isEqualTo(0)
  }

  @Test
  fun `a ready source with unknown duration receives the requested seek`() =
    runTestWithScope { scope ->
      val audio = FakeAudioPlayer()
      val player: Player = player(scope = scope, audio = audio)
      runCurrent()
      player.togglePlayback()
      runCurrent()

      player.seekTo(30_000)
      audio.publish { it.copy(isReady = true) }
      runCurrent()

      assertThat(player.state.value.durationMillis).isEqualTo(0L)
      assertThat(player.state.value.positionMillis).isEqualTo(30_000L)
      assertThat(audio.seekCount).isEqualTo(1)
    }

  @Test
  fun `a second play click cancels playback while the source is preparing`() =
    runTestWithScope { scope ->
      val audio = FakeAudioPlayer().apply { completePlay = false }
      val player: Player = player(scope, audio)
      runCurrent()
      player.togglePlayback()
      player.togglePlayback()
      assertThat(audio.wantsPlayback).isFalse()
      audio.finish()
      runCurrent()
      assertThat(player.state.value.isPlaying).isFalse()
      assertThat(audio.wantsPlayback).isFalse()
    }

  @Test
  fun `pause stops audio resumed by an external control before the player observes it`() =
    runTestWithScope { scope ->
      val audio = FakeAudioPlayer()
      val player = player(scope, audio)
      runCurrent()
      player.togglePlayback()
      runCurrent()
      audio.publish { it.copy(isPlaying = false, playWhenReady = false) }
      runCurrent()
      assertThat(player.state.value.playWhenReady).isFalse()

      // A browser can resume its audio element without a Play command from the app.
      audio.publish { it.copy(isPlaying = true) }
      player.pause()
      runCurrent()
      assertThat(audio.state.value.isPlaying).isFalse()
      assertThat(player.state.value.isPlaying).isFalse()
    }

  @Test
  fun `native pause resets play intent while buffering preserves it`() = runTestWithScope { scope ->
    val audio = FakeAudioPlayer()
    val player: Player = player(scope, audio)
    runCurrent()
    player.togglePlayback()
    runCurrent()
    audio.publish { it.copy(isPlaying = false, playWhenReady = true) }
    runCurrent()
    player.togglePlayback()
    assertThat(audio.wantsPlayback).isFalse()

    player.togglePlayback()
    runCurrent()
    audio.publish { it.copy(isPlaying = false, playWhenReady = true) }
    runCurrent()
    audio.publish { it.copy(isPlaying = false, playWhenReady = false) }
    runCurrent()
    player.togglePlayback()
    assertThat(audio.wantsPlayback).isTrue()
  }

  @Test
  fun `removing all queue entries stops playback`() = runTestWithScope { scope ->
    val audio = FakeAudioPlayer()
    val queue = TestQueue(episodes.take(1))
    val player: Player = player(scope = scope, audio = audio, queue = queue)
    runCurrent()
    player.togglePlayback()
    runCurrent()
    assertThat(player.state.value.isPlaying).isTrue()
    queue.publish(emptyList())
    runCurrent()
    assertThat(player.state.value.isPlaying).isFalse()
    player.togglePlayback()
    assertThat(audio.wantsPlayback).isFalse()
    audio.finish()
    runCurrent()
    assertThat(player.state.value.isPlaying).isFalse()
    assertThat(audio.wantsPlayback).isFalse()
  }

  @Test
  fun `scope exit releases playback and ignores later commands and events`() =
    runTestWithScope { scope ->
      val audio = FakeAudioPlayer()
      val player: Player = player(scope, audio)
      runCurrent()
      player.togglePlayback()
      runCurrent()
      scope.destroy()
      assertThat(audio.closed).isTrue()
      assertThat(player.state.value.isPlaying).isFalse()
      val stopped = player.state.value
      player.togglePlayback()
      player.setSpeed(2f)
      player.seekTo(10_000)
      audio.finish()
      runCurrent()
      assertThat(player.state.value).isEqualTo(stopped)
      assertThat(audio.sources.size).isEqualTo(1)
    }

  /** Opens a fresh user scope for each simulated app launch. */
  private suspend fun TestScope.withPlayer(
    storage: Storage,
    queue: TestQueue,
    audio: AudioPlayer = FakeAudioPlayer(),
    block: (Player) -> Unit,
  ) {
    val scope = Scope.buildTestScope(this)
    try {
      val player = player(scope = scope, audio = audio, queue = queue, storage = storage)
      runCurrent()
      block(player)
    } finally {
      scope.destroyAndWait()
    }
  }

  private fun TestScope.player(
    scope: Scope,
    audio: AudioPlayer,
    queue: TestQueue = TestQueue(episodes),
    storage: Storage = PlayerStorage(),
    history: EpisodeHistoryRepository = FakeEpisodeHistoryRepository(),
    audioSourceResolver: AudioSourceResolver = AudioSourceResolver { it },
    episodeByteStore: Lazy<EpisodeByteStore> = lazy { episodeStore() },
    playbackPreferences: PlaybackPreferences = FakePlaybackPreferences(),
  ): Player {
    lateinit var player: PlayerImpl
    val lastPlayedEpisode = LastPlayedEpisode(player = lazy { player }, storage = storage)
    player =
      PlayerImpl(
        audioPlayer = lazy { audio },
        queueRepository = queue,
        progressRepository = queue,
        lastPlayedEpisode = lastPlayedEpisode,
        audioSourceResolver = audioSourceResolver,
        episodeByteStore = episodeByteStore,
        playbackPreferences = playbackPreferences,
        mainDispatcher = StandardTestDispatcher(testScheduler),
        resumeRewind = resumeRewind(),
      )
    scope.register(player)
    scope.register(lastPlayedEpisode)
    scope.register(EpisodeHistoryRecorder(player = player, history = history))
    scope.register(EpisodeProgressRecorder(player = player, repository = queue))
    return player
  }

  private fun TestScope.resumeRewind(): ResumeRewind =
    ResumeRewind(testScheduler.timeSource.asClock(Instant.fromEpochMilliseconds(0)))

  private fun TestScope.episodeStore(
    files: FakeStorage = FakeStorage(),
    openAudio: suspend (EpisodeKey) -> DownloadedAudio? = { null },
  ): EpisodeByteStore =
    EpisodeByteStore(
      scope = backgroundScope,
      http = EpisodeHttpClient,
      openAudio = openAudio,
      cache = EpisodeChunkCache(directory = files.files, byteLimit = EpisodeChunkCache.CHUNK_SIZE),
    )

  private fun FakeStorage.firstCachedChunk(episode: EpisodeSnapshot): List<Byte>? {
    val key = EpisodeByteStore.cacheKey(feedUrl = episode.feedUrl, episodeId = episode.episode.id)
    return fileContent("$key/0")?.toList()
  }

  private fun episode(number: Int, duration: Duration? = null): EpisodeSnapshot =
    EpisodeSnapshot(
      feedUrl = "https://example.org/feed.xml",
      podcastTitle = "Test show",
      artworkUrl = null,
      episode =
        PodcastEpisode(
          id = "$number",
          title = "Episode $number",
          description = null,
          author = null,
          artworkUrl = null,
          publishedAt = null,
          duration = duration,
          enclosure =
            PodcastEnclosure(
              url = "https://example.org/episode-$number.mp3",
              type = "audio/mpeg",
              length = null,
            ),
        ),
    )

  private object EpisodeHttpClient : HttpClient {
    override suspend fun <T : Any> get(
      url: String,
      parameters: Map<String, String>,
      retryUncompressed: Boolean,
      decode: (String) -> T,
    ): HttpResponse<T> = error("Playback must stream the audio response")

    override suspend fun getStream(
      url: String,
      start: Long?,
      endInclusive: Long?,
      ifRange: String?,
      onResponse: suspend (HttpClient.StreamResponse) -> Unit,
    ) {
      onResponse(
        object : HttpClient.StreamResponse {
          override val status = 200

          private var sent = false

          override fun header(name: String): String? =
            when (name) {
              "Content-Length" -> "1"
              "Content-Type" -> "audio/mpeg"
              else -> null
            }

          override suspend fun read(maxBytes: Int): ByteArray {
            if (sent) {
              return byteArrayOf()
            }
            sent = true
            return byteArrayOf(1)
          }
        },
      )
    }
  }

  /** Keeps playback preferences available across player lifetimes. */
  private class PlayerStorage : Storage by FakeStorage(), DataStore<Preferences> {
    override val data: StateFlow<Preferences>
      field = MutableStateFlow(emptyPreferences())

    override fun preferences(name: String): DataStore<Preferences> = this

    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
      data.value = transform(data.value)
      return data.value
    }
  }

  private class TestQueue(initial: List<EpisodeSnapshot> = emptyList()) :
    QueueRepository, EpisodeProgressRepository {
    private val episodeIds = mutableMapOf<EpisodeKey, LocalEpisodeId>()
    private val saved = mutableMapOf<LocalEpisodeId, EpisodeProgress>()
    override val episodes: StateFlow<List<EpisodeSnapshot>?>
      field = MutableStateFlow(initial)

    override val queuedProgress: StateFlow<Map<EpisodeKey, EpisodeProgress>?>
      field = MutableStateFlow<Map<EpisodeKey, EpisodeProgress>?>(progressFor(initial))

    var submitWrite: (() -> Unit) -> Unit = { it() }
    var lastRemoval: QueueRepository.RemovalReason? = null
      private set

    fun publish(episodes: List<EpisodeSnapshot>) {
      this.episodes.value = episodes
      queuedProgress.value = progressFor(episodes)
    }

    fun setProgressLoaded(loaded: Boolean) {
      queuedProgress.value = if (loaded) progressFor(episodes.value.orEmpty()) else null
    }

    fun refresh(previous: EpisodeSnapshot, replacement: EpisodeSnapshot) {
      episodeIds[replacement.episodeKey] = episodeIds.getValue(previous.episodeKey)
      publish(episodes.value.orEmpty().map { if (it == previous) replacement else it })
    }

    override fun saveProgress(episode: EpisodeSnapshot, progress: EpisodeProgress) {
      saved[progress.episodeId] = progress
      queuedProgress.value = progressFor(episodes.value.orEmpty())
    }

    private fun progressFor(
      episodes: List<EpisodeSnapshot>,
    ): Map<EpisodeKey, EpisodeProgress> = episodes.associate { episode ->
      val key = episode.episodeKey
      val id = episodeIds.getOrPut(key) { LocalEpisodeId(episodeIds.size + 1L) }
      key to
        (saved[id]
          ?: EpisodeProgress(episodeId = id, position = Duration.ZERO, isCompleted = false))
    }

    override fun save(episode: EpisodeSnapshot, atFront: Boolean) {
      submitWrite {
        val queued = episodes.value.orEmpty()
        if (queued.none { it.episodeKey == episode.episodeKey }) {
          publish(if (atFront) listOf(episode) + queued else queued + episode)
        }
      }
    }

    override fun playNext(episode: EpisodeSnapshot, current: EpisodeSnapshot?) =
      error("Playback must not reorder the queue")

    override fun remove(episode: EpisodeSnapshot, reason: QueueRepository.RemovalReason) {
      lastRemoval = reason
      submitWrite {
        publish(episodes.value.orEmpty().filterNot { it.episodeKey == episode.episodeKey })
      }
    }

    override fun removeWithUndo(episode: EpisodeSnapshot, onRemoved: (undo: () -> Unit) -> Unit) =
      error("Playback must not offer undo")

    override fun move(episode: EpisodeSnapshot, target: EpisodeSnapshot) =
      error("Playback must not reorder the queue")
  }

  private class FakeAudioPlayer : AudioPlayer() {
    override val state: StateFlow<State>
      field = MutableStateFlow(State())

    val sources = mutableListOf<String>()
    var playbackSpeed = 1f
    var seekCount = 0
    var lastSeekRequestId = 0
    var wantsPlayback = false
    var completePlay = true
    var deferPlaybackCommands = false
    var completeSeek = true
    var closed = false

    override fun load(source: String) {
      sources += source
      state.value = State(source = source)
    }

    override fun clear() {
      wantsPlayback = false
      state.value = State()
    }

    override fun play() {
      wantsPlayback = true
      if (!deferPlaybackCommands) {
        publish { it.copy(isPlaying = completePlay, playWhenReady = true) }
      }
    }

    override fun pause() {
      wantsPlayback = false
      if (!deferPlaybackCommands) {
        publish { it.copy(isPlaying = false, playWhenReady = false) }
      }
    }

    override fun seekTo(positionMillis: Long, requestId: Int) {
      seekCount++
      lastSeekRequestId = requestId
      if (completeSeek) {
        publish { it.copy(positionMillis = positionMillis, appliedSeekRequestId = requestId) }
      }
    }

    override fun setSpeed(speed: Float) {
      this.playbackSpeed = speed
    }

    override fun close() {
      closed = true
    }

    fun publish(update: (State) -> State) {
      state.update(update)
    }

    fun publisherChanged(error: String? = "The publisher replaced the audio.") {
      publish {
        it.copy(
          isPlaying = false,
          playWhenReady = false,
          isReady = false,
          error = error,
          requiresFreshSource = true,
        )
      }
    }

    fun finish() {
      publish {
        it.copy(
          hasEnded = true,
          isPlaying = false,
          playWhenReady = false,
          positionMillis = it.durationMillis,
        )
      }
    }
  }
}
