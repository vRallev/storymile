package software.ralf.storymile.episodedetails

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import kotlin.test.Test
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import software.ralf.app.platform.presenter.backstack.nav3.FakePresenterBackstackScope
import software.ralf.app.platform.presenter.backstack.nav3.withPresenterBackstackScope
import software.ralf.app.platform.presenter.compose.test
import software.ralf.storymile.player.testing.FakePlayer
import software.ralf.storymile.podcast.PodcastEnclosure
import software.ralf.storymile.podcast.PodcastEpisode
import software.ralf.storymile.podcast.QueueRepository
import software.ralf.storymile.podcast.QueuedEpisode
import software.ralf.storymile.podcast.SavedEpisode
import software.ralf.storymile.podcast.testing.FakeSavedEpisodeRepository

class EpisodeDetailsPresenterImplTest {
  private val player = FakePlayer()
  private val details =
    EpisodeDetails(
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
  fun `play now requests the displayed episode while the queue is loading`() = runTest {
    val presenter =
      EpisodeDetailsPresenterImpl(
        details = details,
        player = player,
        queue = RecordingQueue(),
        savedEpisodes = FakeSavedEpisodeRepository(),
      )
    presenter.withPresenterBackstackScope(FakePresenterBackstackScope()).test(this) {
      awaitItem().onPlayNow()
      assertThat(player.playRequests)
        .containsExactly(
          QueuedEpisode(
            feedUrl = details.feedUrl,
            podcastTitle = details.podcastTitle,
            artworkUrl = details.artworkUrl,
            episode = details.episode,
          ),
        )
    }
  }

  @Test
  fun `queue button adds episode metadata and removes only the selected episode`() = runTest {
    val queue = RecordingQueue()
    val savedEpisodes = FakeSavedEpisodeRepository()
    val queuedEpisode =
      QueuedEpisode(
        feedUrl = details.feedUrl,
        podcastTitle = details.podcastTitle,
        artworkUrl = details.artworkUrl,
        episode = details.episode,
      )
    val otherFeedEpisode = queuedEpisode.copy(feedUrl = "https://example.test/other-feed")
    val presenter =
      EpisodeDetailsPresenterImpl(
        details = details,
        player = player,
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
      assertThat(checkNotNull(queue.episodes.value))
        .containsExactly(otherFeedEpisode, queuedEpisode)

      queued.onToggleQueue()
      assertThat(awaitItem().isQueued).isFalse()
      assertThat(checkNotNull(queue.episodes.value)).containsExactly(otherFeedEpisode)
    }
  }

  @Test
  fun `save button stores and removes the selected episode independently of other feeds`() =
    runTest {
      val savedEpisodes = FakeSavedEpisodeRepository()
      val selected =
        SavedEpisode(
          feedUrl = details.feedUrl,
          podcastTitle = details.podcastTitle,
          artworkUrl = details.artworkUrl,
          episode = details.episode,
        )
      val otherFeedEpisode = selected.copy(feedUrl = "https://example.test/other-feed")
      val presenter =
        EpisodeDetailsPresenterImpl(
          details = details,
          player = player,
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
          .containsExactly(selected, otherFeedEpisode)

        saved.onToggleSave()
        assertThat(awaitItem().isSaved).isFalse()
        assertThat(checkNotNull(savedEpisodes.episodes.value)).containsExactly(otherFeedEpisode)
      }
    }

  @Test
  fun `unrelated queue changes preserve the current details model`() = runTest {
    val queued =
      QueuedEpisode(
        feedUrl = details.feedUrl,
        podcastTitle = details.podcastTitle,
        artworkUrl = null,
        episode = details.episode,
      )
    val queue = RecordingQueue().apply { load(listOf(queued)) }
    var savedReads = 0
    val saved =
      SavedEpisode(
        feedUrl = details.feedUrl,
        podcastTitle = details.podcastTitle,
        artworkUrl = null,
        episode = details.episode,
      )
    val savedEpisodes =
      FakeSavedEpisodeRepository().apply {
        load(
          object : AbstractList<SavedEpisode>() {
            override val size = 1

            override fun get(index: Int): SavedEpisode {
              require(index == 0)
              savedReads++
              return saved
            }
          },
        )
      }
    val presenter =
      EpisodeDetailsPresenterImpl(
        details = details,
        player = player,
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
    override val episodes: StateFlow<List<QueuedEpisode>?>
      field = MutableStateFlow<List<QueuedEpisode>?>(null)

    fun load(episodes: List<QueuedEpisode>) {
      this.episodes.value = episodes
    }

    override fun save(episode: QueuedEpisode, atFront: Boolean, onComplete: (Boolean) -> Unit) {
      check(!atFront)
      episodes.value = checkNotNull(episodes.value) + episode
      onComplete(true)
    }

    override fun remove(episode: QueuedEpisode) {
      episodes.value =
        checkNotNull(episodes.value).filterNot {
          it.feedUrl == episode.feedUrl && it.episode.id == episode.episode.id
        }
    }

    override fun removeWithUndo(episode: QueuedEpisode, onRemoved: (undo: () -> Unit) -> Unit) =
      error("Unexpected queue removal with undo")

    override fun move(episode: QueuedEpisode, target: QueuedEpisode) =
      error("Unexpected queue reorder")
  }
}
