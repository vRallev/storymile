package software.ralf.storymile.episodedetails

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isTrue
import kotlin.test.Test
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import software.ralf.app.platform.presenter.backstack.nav3.FakePresenterBackstackScope
import software.ralf.app.platform.presenter.backstack.nav3.withPresenterBackstackScope
import software.ralf.app.platform.presenter.compose.test
import software.ralf.storymile.discovery.testing.TestPodcastCatalog
import software.ralf.storymile.downloads.DownloadGate.Access
import software.ralf.storymile.downloads.DownloadRepository
import software.ralf.storymile.downloads.DownloadRepository.Status
import software.ralf.storymile.downloads.episodeDownloadAction
import software.ralf.storymile.downloads.testing.FakeDownloadGate
import software.ralf.storymile.downloads.testing.FakeDownloadRepository
import software.ralf.storymile.episodedetails.EpisodeLinkActions.CopyResult
import software.ralf.storymile.player.Player
import software.ralf.storymile.player.testing.FakePlayer
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.PodcastEnclosure
import software.ralf.storymile.podcast.PodcastEpisode
import software.ralf.storymile.podcast.QueueRepository
import software.ralf.storymile.podcast.testing.FakeSavedEpisodeRepository

class EpisodeDetailsPresenterImplTest {
  private val player = FakePlayer()
  private val catalog = TestPodcastCatalog()
  private val shared = mutableListOf<Pair<String, String>>()
  private val copied = mutableListOf<String>()
  private val links =
    object : EpisodeLinkActions {
      override fun share(title: String, url: String): Boolean = shared.add(title to url)

      override suspend fun copy(url: String): CopyResult {
        copied += url
        return CopyResult.COPIED
      }
    }
  private val gate = FakeDownloadGate()
  private val downloads = FakeDownloadRepository()
  private val details =
    EpisodeSnapshot(
      feedUrl = "https://example.test/feed",
      podcastTitle = "The Show",
      artworkUrl = "https://example.test/show.png",
      episode =
        PodcastEpisode(
          id = "episode-id",
          title = "The Episode",
          description = null,
          author = null,
          artworkUrl = null,
          publishedAt = null,
          duration = null,
          enclosure =
            PodcastEnclosure(
              url = "https://example.test/episode.mp3",
              type = null,
              length = null,
            ),
        ),
    )

  @Test
  fun `manual downloads follow the episode key and gate across access changes`() = runTest {
    val presenter: EpisodeDetailsPresenter<EpisodeDetailsPresenterImpl.Model> =
      EpisodeDetailsPresenterImpl(
        details = details,
        player = player,
        links = links,
        catalog = catalog,
        downloads = downloads,
        downloadGate = gate,
        queue = RecordingQueue(),
        savedEpisodes = FakeSavedEpisodeRepository(),
      )
    presenter.withPresenterBackstackScope(FakePresenterBackstackScope()).test(this) {
      val start = checkNotNull(awaitItem().download?.onClick)
      downloads.download(details.copy(feedUrl = "another-feed"))
      runCurrent()
      expectNoEvents()
      start()
      val pending = checkNotNull(awaitItem().download)
      assertThat(pending.status).isEqualTo(Status.Pending)
      val request = downloads.state.value.downloads.first()
      assertThat(request.automatic).isFalse()
      assertThat(request.episode).isEqualTo(details)
      checkNotNull(pending.onClick).invoke()
      assertThat(awaitItem().download?.status).isNull()

      gate.setAccess(Access.LOCKED)
      assertThat(checkNotNull(awaitItem().download).onClick).isNull()
      val complete = request.copy(status = Status.Complete(123))
      downloads.setState(downloads.state.value.copy(downloads = listOf(complete)))
      val retained = checkNotNull(awaitItem().download)
      assertThat(retained.status).isEqualTo(complete.status)
      assertThat(retained.onClick).isNull()
      gate.setAccess(Access.UNAVAILABLE)
      assertThat(awaitItem().download).isNull()
    }
  }

  @Test
  fun `a stale cancel action cannot stop a replacement request for the same episode`() = runTest {
    val repository: DownloadRepository = downloads
    repository.download(details)
    val action =
      repository.episodeDownloadAction(episode = details, gate = gate, scope = backgroundScope)
    val cancelFirst = checkNotNull(action.value?.onClick)
    cancelFirst()
    repository.download(details)
    runCurrent()

    cancelFirst()
    assertThat(repository.state.value.downloads.single().status).isEqualTo(Status.Pending)
    checkNotNull(action.value?.onClick).invoke()
    assertThat(repository.state.value.downloads).isEmpty()
  }

  @Test
  fun `share and copy use the same publisher page for the displayed episode`() = runTest {
    val url = "https://example.test/stories/1"
    val presenter: EpisodeDetailsPresenter<EpisodeDetailsPresenterImpl.Model> =
      EpisodeDetailsPresenterImpl(
        details = details.copy(episode = details.episode.copy(link = url)),
        player = player,
        links = links,
        catalog = catalog,
        downloads = downloads,
        downloadGate = gate,
        queue = RecordingQueue(),
        savedEpisodes = FakeSavedEpisodeRepository(),
      )
    presenter.withPresenterBackstackScope(FakePresenterBackstackScope()).test(this) {
      val model = awaitItem()
      assertThat(checkNotNull(model.onCopyLink).invoke()).isEqualTo(CopyResult.COPIED)
      assertThat(copied).containsExactly(url)
      assertThat(catalog.episodeLinks).isEmpty()
      assertThat(shared).isEmpty()
      assertThat(checkNotNull(model.onShare).invoke()).isTrue()
      assertThat(shared).containsExactly(details.episode.title to url)
    }
  }

  @Test
  fun `share and copy become available together when the catalog matches the episode`() = runTest {
    val presenter: EpisodeDetailsPresenter<EpisodeDetailsPresenterImpl.Model> =
      EpisodeDetailsPresenterImpl(
        details = details,
        player = player,
        links = links,
        catalog = catalog,
        downloads = downloads,
        downloadGate = gate,
        queue = RecordingQueue(),
        savedEpisodes = FakeSavedEpisodeRepository(),
      )
    presenter.withPresenterBackstackScope(FakePresenterBackstackScope()).test(this) {
      val pending = awaitItem()
      assertThat(pending.onShare).isNull()
      assertThat(pending.onCopyLink).isNull()
      val url = "https://podcasts.apple.com/us/podcast/episode/id123?i=456"
      catalog.episodeLinks.getValue(details.feedUrl to details.episode.id).value = url
      val model = awaitItem()
      assertThat(checkNotNull(model.onShare).invoke()).isTrue()
      assertThat(checkNotNull(model.onCopyLink).invoke()).isEqualTo(CopyResult.COPIED)
      assertThat(shared).containsExactly(details.episode.title to url)
      assertThat(copied).containsExactly(url)
    }
  }

  @Test
  fun `play now requests the displayed episode while the queue is loading`() = runTest {
    val presenter =
      EpisodeDetailsPresenterImpl(
        details = details,
        player = player,
        links = links,
        catalog = catalog,
        downloads = downloads,
        downloadGate = gate,
        queue = RecordingQueue(),
        savedEpisodes = FakeSavedEpisodeRepository(),
      )
    presenter.withPresenterBackstackScope(FakePresenterBackstackScope()).test(this) {
      val model = awaitItem()
      assertThat(model.onShare).isNull()
      assertThat(model.onCopyLink).isNull()
      model.onPlayNow()
      assertThat(player.playRequests).containsExactly(details)
    }
  }

  @Test
  fun `play next follows the latest selection without restarting playback`() = runTest {
    val first = details.copy(feedUrl = "first")
    val second = details.copy(feedUrl = "second")
    val queue = RecordingQueue()
    val presenter: EpisodeDetailsPresenter<EpisodeDetailsPresenterImpl.Model> =
      EpisodeDetailsPresenterImpl(
        details = details,
        player = player,
        links = links,
        catalog = catalog,
        downloads = downloads,
        downloadGate = gate,
        queue = queue,
        savedEpisodes = FakeSavedEpisodeRepository(),
      )
    presenter.withPresenterBackstackScope(FakePresenterBackstackScope()).test(this) {
      assertThat(awaitItem().onPlayNext).isNull()
      player.publish(Player.State(episode = first))
      queue.load(listOf(first, second, details))
      val playNext = checkNotNull(awaitItem().onPlayNext)
      player.publish(Player.State(episode = second))
      assertThat(awaitItem().onPlayNext).isNull()
      playNext()
      assertThat(queue.nextRequest).isEqualTo(details to second)
      assertThat(player.playRequests).isEmpty()
      player.publish(Player.State(episode = details))
      runCurrent()
      expectNoEvents()

      // At the last row, the first episode is already next.
      queue.load(listOf(details, first, second))
      player.publish(Player.State(episode = second))
      runCurrent()
      expectNoEvents()
    }
  }

  @Test
  fun `queue button adds episode metadata and removes only the selected episode`() = runTest {
    val queue = RecordingQueue()
    val savedEpisodes = FakeSavedEpisodeRepository()
    val otherFeedEpisode = details.copy(feedUrl = "https://example.test/other-feed")
    val presenter =
      EpisodeDetailsPresenterImpl(
        details = details,
        player = player,
        links = links,
        catalog = catalog,
        downloads = downloads,
        downloadGate = gate,
        queue = queue,
        savedEpisodes = savedEpisodes,
      )
    presenter.withPresenterBackstackScope(FakePresenterBackstackScope()).test(this) {
      assertThat(awaitItem().queueEnabled).isFalse()
      queue.load(listOf(otherFeedEpisode))
      val ready = awaitItem()
      assertThat(ready.queueEnabled).isTrue()
      assertThat(ready.isQueued).isFalse()

      ready.onToggleQueue()
      val queued = awaitItem()
      assertThat(queued.isQueued).isTrue()
      assertThat(checkNotNull(queue.episodes.value)).containsExactly(otherFeedEpisode, details)

      queued.onToggleQueue()
      assertThat(awaitItem().isQueued).isFalse()
      assertThat(checkNotNull(queue.episodes.value)).containsExactly(otherFeedEpisode)
    }
  }

  @Test
  fun `save button stores and removes the selected episode independently of other feeds`() =
    runTest {
      val savedEpisodes = FakeSavedEpisodeRepository()
      val otherFeedEpisode = details.copy(feedUrl = "https://example.test/other-feed")
      val presenter =
        EpisodeDetailsPresenterImpl(
          details = details,
          player = player,
          links = links,
          catalog = catalog,
          downloads = downloads,
          downloadGate = gate,
          queue = RecordingQueue(),
          savedEpisodes = savedEpisodes,
        )
      presenter.withPresenterBackstackScope(FakePresenterBackstackScope()).test(this) {
        val loading = awaitItem()
        assertThat(loading.saveEnabled).isFalse()
        loading.onToggleSave()
        savedEpisodes.load(listOf(otherFeedEpisode))

        val ready = awaitItem()
        assertThat(ready.saveEnabled).isTrue()
        assertThat(ready.isSaved).isFalse()

        ready.onToggleSave()
        val saved = awaitItem()
        assertThat(saved.isSaved).isTrue()
        assertThat(checkNotNull(savedEpisodes.episodes.value))
          .containsExactly(details, otherFeedEpisode)

        saved.onToggleSave()
        assertThat(awaitItem().isSaved).isFalse()
        assertThat(checkNotNull(savedEpisodes.episodes.value)).containsExactly(otherFeedEpisode)
      }
    }

  @Test
  fun `unrelated queue changes preserve the current details model`() = runTest {
    val queued = details.copy(artworkUrl = null)
    val queue = RecordingQueue().apply { load(listOf(queued)) }
    var savedReads = 0
    val savedEpisodes =
      FakeSavedEpisodeRepository().apply {
        load(
          object : AbstractList<EpisodeSnapshot>() {
            override val size = 1

            override fun get(index: Int): EpisodeSnapshot {
              require(index == 0)
              savedReads++
              return queued
            }
          },
        )
      }
    val presenter =
      EpisodeDetailsPresenterImpl(
        details = details,
        player = player,
        links = links,
        catalog = catalog,
        downloads = downloads,
        downloadGate = gate,
        queue = queue,
        savedEpisodes = savedEpisodes,
      )
    presenter.withPresenterBackstackScope(FakePresenterBackstackScope()).test(this) {
      assertThat(awaitItem().isQueued).isTrue()
      val initialSavedReads = savedReads
      queue.load(listOf(queued.copy(feedUrl = "another-feed"), queued))
      runCurrent()
      expectNoEvents()
      queue.load(emptyList())
      assertThat(awaitItem().isQueued).isFalse()
      assertThat(savedReads).isEqualTo(initialSavedReads)
    }
  }

  private class RecordingQueue : QueueRepository {
    override val episodes: StateFlow<List<EpisodeSnapshot>?>
      field = MutableStateFlow<List<EpisodeSnapshot>?>(null)

    var nextRequest: Pair<EpisodeSnapshot, EpisodeSnapshot?>? = null
      private set

    override fun playNext(episode: EpisodeSnapshot, current: EpisodeSnapshot?) {
      nextRequest = episode to current
    }

    fun load(episodes: List<EpisodeSnapshot>) {
      this.episodes.value = episodes
    }

    override fun save(episode: EpisodeSnapshot, atFront: Boolean) {
      check(!atFront)
      episodes.value = checkNotNull(episodes.value) + episode
    }

    override fun remove(episode: EpisodeSnapshot, reason: QueueRepository.RemovalReason) {
      episodes.value =
        checkNotNull(episodes.value).filterNot {
          it.episodeKey == episode.episodeKey
        }
    }

    override fun removeWithUndo(episode: EpisodeSnapshot, onRemoved: (undo: () -> Unit) -> Unit) =
      error("Unexpected queue removal with undo")

    override fun move(episode: EpisodeSnapshot, target: EpisodeSnapshot) =
      error("Unexpected queue reorder")
  }
}
