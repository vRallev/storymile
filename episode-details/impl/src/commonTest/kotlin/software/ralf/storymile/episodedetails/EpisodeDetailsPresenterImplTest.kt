package software.ralf.storymile.episodedetails

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import kotlin.test.Test
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import software.ralf.app.platform.presenter.backstack.nav3.FakePresenterBackstackScope
import software.ralf.app.platform.presenter.backstack.nav3.withPresenterBackstackScope
import software.ralf.app.platform.presenter.compose.test
import software.ralf.storymile.player.testing.FakePlayer
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.PodcastEnclosure
import software.ralf.storymile.podcast.PodcastEpisode
import software.ralf.storymile.podcast.testing.FakeQueueRepository
import software.ralf.storymile.podcast.testing.FakeSavedEpisodeRepository

class EpisodeDetailsPresenterImplTest {
  private val player = FakePlayer()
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
  fun `play now requests the displayed episode while the queue is loading`() = runTest {
    val presenter =
      EpisodeDetailsPresenterImpl(
        details = details,
        player = player,
        queue = FakeQueueRepository(),
        savedEpisodes = FakeSavedEpisodeRepository(),
      )
    presenter.withPresenterBackstackScope(FakePresenterBackstackScope()).test(this) {
      awaitItem().onPlayNow()
      assertThat(player.playRequests).containsExactly(details)
    }
  }

  @Test
  fun `queue and save track the selected feed independently`() = runTest {
    val queue = FakeQueueRepository()
    val savedEpisodes = FakeSavedEpisodeRepository()
    val other = details.copy(feedUrl = "https://example.test/other-feed")
    val presenter =
      EpisodeDetailsPresenterImpl(
        details = details,
        player = player,
        queue = queue,
        savedEpisodes = savedEpisodes,
      )
    presenter.withPresenterBackstackScope(FakePresenterBackstackScope()).test(this) {
      val loading = awaitItem()
      assertThat(loading.queueEnabled).isFalse()
      assertThat(loading.saveEnabled).isFalse()
      loading.onToggleQueue()
      loading.onToggleSave()

      queue.load(listOf(other))
      val ready = awaitItem()
      assertThat(ready.queueEnabled).isTrue()
      assertThat(ready.isQueued).isFalse()
      assertThat(ready.saveEnabled).isFalse()
      ready.onToggleQueue()
      assertThat(awaitItem().isQueued).isTrue()
      assertThat(checkNotNull(queue.episodes.value)).containsExactly(other, details)

      savedEpisodes.load(listOf(other))
      val queued = awaitItem()
      assertThat(queued.saveEnabled).isTrue()
      assertThat(queued.isSaved).isFalse()
      queued.onToggleSave()
      val both = awaitItem()
      assertThat(both.isQueued).isTrue()
      assertThat(both.isSaved).isTrue()
      assertThat(checkNotNull(savedEpisodes.episodes.value)).containsExactly(details, other)

      both.onToggleQueue()
      val saved = awaitItem()
      assertThat(saved.isQueued).isFalse()
      assertThat(saved.isSaved).isTrue()
      assertThat(checkNotNull(queue.episodes.value)).containsExactly(other)

      saved.onToggleSave()
      assertThat(awaitItem().isSaved).isFalse()
      assertThat(checkNotNull(savedEpisodes.episodes.value)).containsExactly(other)
    }
  }

  @Test
  fun `unrelated queue changes preserve the current details model`() = runTest {
    val queued = details.copy(artworkUrl = null)
    val queue = FakeQueueRepository(listOf(queued))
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
}
