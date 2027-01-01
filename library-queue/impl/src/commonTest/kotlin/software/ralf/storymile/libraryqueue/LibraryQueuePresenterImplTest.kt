package software.ralf.storymile.libraryqueue

import androidx.compose.runtime.Composable
import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import assertk.assertions.isTrue
import kotlin.test.Test
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.compose.ComposePresenter
import software.ralf.app.platform.presenter.compose.test
import software.ralf.storymile.downloads.DownloadRepository.Status
import software.ralf.storymile.downloads.delete
import software.ralf.storymile.downloads.testing.FakeDownloadRepository
import software.ralf.storymile.episodedetails.EpisodeDetailsPresenter
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.PodcastEnclosure
import software.ralf.storymile.podcast.PodcastEpisode
import software.ralf.storymile.podcast.QueueRepository

class LibraryQueuePresenterImplTest {
  private val downloads = FakeDownloadRepository()

  @Test
  fun `the queue marks only completed copies without changing the open episode`() = runTest {
    val first = episode("shared")
    val second = first.copy(feedUrl = "https://example.test/second-feed")
    val queue = TestQueue(listOf(first, second))
    downloads.download(first)
    val presenter = LibraryQueuePresenterImpl(queue, DetailsFactory, downloads)
    presenter.withRendererModel().test(this) {
      val list = awaitItem().list
      assertThat(list.downloadedEpisodes).isEmpty()
      list.onSelect(second)
      awaitItem()

      val state = downloads.state.value
      val request = state.downloads.single()
      val partial = request.copy(status = Status.Downloading(bytes = 64, total = 128))
      downloads.setState(state.copy(downloads = listOf(partial)))
      runCurrent()
      expectNoEvents()

      val file = request.copy(status = Status.Complete(128))
      downloads.setState(state.copy(downloads = listOf(file)))
      val completed = awaitItem()
      assertThat(completed.list.downloadedEpisodes).isEqualTo(setOf(first.episodeKey))
      assertThat(completed.openedEpisode).isEqualTo(DetailsModel(second.episodeKey))

      // Transfers can replace one completed file with another between UI updates.
      val other = file.copy(id = file.id + 1, episode = second)
      downloads.setState(state.copy(downloads = listOf(partial, other)))
      val updated = awaitItem()
      assertThat(updated.list.downloadedEpisodes).isEqualTo(setOf(second.episodeKey))
      assertThat(completed.list.downloadedEpisodes).isEqualTo(setOf(first.episodeKey))

      val progress = partial.copy(status = Status.Downloading(bytes = 96, total = 128))
      downloads.setState(state.copy(downloads = listOf(progress, other)))
      runCurrent()
      expectNoEvents()

      downloads.delete(other.id)
      val removed = awaitItem()
      assertThat(removed.list.downloadedEpisodes).isEmpty()
      assertThat(removed.openedEpisode).isEqualTo(DetailsModel(second.episodeKey))
    }
  }

  @Test
  fun `removing the opened episode selects the first remaining entry`() = runTest {
    val episodes = listOf(episode("first"), episode("middle"), episode("last"))
    episodes.indices.forEach { index ->
      val queue = TestQueue(episodes)
      val presenter = LibraryQueuePresenterImpl(queue, DetailsFactory, downloads)
      presenter.withRendererModel().test(this) {
        val list = awaitItem().list
        val selected = checkNotNull(list.episodes)[index]
        list.onSelect(selected)
        val opened = awaitItem()
        assertThat(opened.openedEpisode).isEqualTo(DetailsModel(selected.episodeKey))

        opened.list.onRemove(selected)
        val removed = awaitItem()
        val remaining = checkNotNull(removed.list.episodes)
        assertThat(remaining.map { it.episode.id })
          .isEqualTo(
            episodes.filterIndexed { position, _ -> position != index }.map { it.episode.id },
          )
        assertThat(removed.openedEpisode).isNull()
        assertThat(removed.list.selection?.episodeKey).isEqualTo(remaining.first().episodeKey)
        assertThat(removed.list.selection?.content)
          .isEqualTo(DetailsModel(remaining.first().episodeKey))
        cancelAndIgnoreRemainingEvents()
      }
    }
  }

  @Test
  fun `an external removal of the last opened episode clears details`() = runTest {
    val episode = episode("last")
    val queue = TestQueue(listOf(episode))
    val presenter = LibraryQueuePresenterImpl(queue, DetailsFactory, downloads)
    presenter.withRendererModel().test(this) {
      val list = awaitItem().list
      list.onSelect(checkNotNull(list.episodes).single())
      awaitItem()

      queue.load(emptyList())
      val empty = awaitItem()
      assertThat(empty.isEmpty).isTrue()
      assertThat(empty.openedEpisode).isNull()
      assertThat(empty.list.selection).isNull()

      // Re-adding the episode must not restore the removed navigation destination.
      queue.load(listOf(episode))
      val restored = awaitItem()
      assertThat(restored.openedEpisode).isNull()
      assertThat(restored.list.selection?.episodeKey)
        .isEqualTo(checkNotNull(restored.list.episodes).single().episodeKey)
      cancelAndIgnoreRemainingEvents()
    }
  }

  @Test
  fun `removing a selected episode with separators in its identity closes only its details`() =
    runTest {
      val other = episode("part#id")
      val selected = episode("id").copy(feedUrl = "${other.feedUrl}#part")
      val queue = TestQueue(listOf(other, selected))
      LibraryQueuePresenterImpl(queue, DetailsFactory, downloads).withRendererModel().test(this) {
        val list = awaitItem().list
        list.onSelect(checkNotNull(list.episodes).last())
        awaitItem()

        queue.load(listOf(other))
        val removed = awaitItem()
        assertThat(removed.openedEpisode).isNull()
        assertThat(removed.list.selection?.episodeKey)
          .isEqualTo(checkNotNull(removed.list.episodes).single().episodeKey)
        cancelAndIgnoreRemainingEvents()
      }
    }

  @Test
  fun `loading and removing another feed preserve the opened episode`() = runTest {
    val first = episode("same-id")
    val second = first.copy(feedUrl = "https://example.test/other-feed")
    val queue = TestQueue(listOf(first, second))
    val presenter = LibraryQueuePresenterImpl(queue, DetailsFactory, downloads)
    presenter.withRendererModel().test(this) {
      val list = awaitItem().list
      val selected = checkNotNull(list.episodes).last()
      list.onSelect(selected)
      awaitItem()

      queue.load(null)
      val loading = awaitItem()
      assertThat(loading.list.episodes).isNull()
      assertThat(loading.openedEpisode).isEqualTo(DetailsModel(selected.episodeKey))

      queue.load(listOf(first, second))
      val loaded = awaitItem()
      loaded.list.onRemove(checkNotNull(loaded.list.episodes).first())
      val removed = awaitItem()
      assertThat(removed.openedEpisode).isEqualTo(DetailsModel(selected.episodeKey))
      assertThat(removed.list.selection?.episodeKey).isEqualTo(selected.episodeKey)
    }
  }

  private fun LibraryQueuePresenterImpl.withRendererModel() =
    ComposePresenter<Unit, LibraryQueuePresenterImpl.Model> { present(it) }

  private fun episode(id: String): EpisodeSnapshot =
    EpisodeSnapshot(
      feedUrl = "https://example.test/feed",
      podcastTitle = "The Show",
      artworkUrl = null,
      episode =
        PodcastEpisode(
          id = id,
          title = id,
          description = null,
          author = null,
          artworkUrl = null,
          publishedAt = null,
          duration = null,
          enclosure =
            PodcastEnclosure(
              url = "https://example.test/$id.mp3",
              type = null,
              length = null,
            ),
        ),
    )

  private class TestQueue(initial: List<EpisodeSnapshot>) : QueueRepository {
    override val episodes: StateFlow<List<EpisodeSnapshot>?>
      field = MutableStateFlow<List<EpisodeSnapshot>?>(initial)

    fun load(episodes: List<EpisodeSnapshot>?) {
      this.episodes.value = episodes
    }

    override fun save(episode: EpisodeSnapshot, atFront: Boolean) {
      val queued = checkNotNull(episodes.value)
      if (queued.none { it.episodeKey == episode.episodeKey }) {
        episodes.value = if (atFront) listOf(episode) + queued else queued + episode
      }
    }

    override fun playNext(episode: EpisodeSnapshot, current: EpisodeSnapshot?) =
      error("Unexpected Play next")

    override fun remove(episode: EpisodeSnapshot, reason: QueueRepository.RemovalReason) {
      episodes.value =
        checkNotNull(episodes.value).filterNot {
          it.feedUrl == episode.feedUrl && it.episode.id == episode.episode.id
        }
    }

    override fun removeWithUndo(episode: EpisodeSnapshot, onRemoved: (undo: () -> Unit) -> Unit) {
      val before = episodes.value
      remove(episode)
      if (episodes.value != before) {
        onRemoved { error("Unexpected Undo") }
      }
    }

    override fun move(episode: EpisodeSnapshot, target: EpisodeSnapshot) = Unit
  }

  private object DetailsFactory : EpisodeDetailsPresenter.Factory {
    override fun create(details: EpisodeSnapshot): EpisodeDetailsPresenter<*> =
      object : EpisodeDetailsPresenter<DetailsModel> {
        @Composable
        override fun present(input: Unit): DetailsModel = DetailsModel(details.episodeKey)
      }
  }

  private data class DetailsModel(val episodeKey: EpisodeKey) : BaseModel
}
