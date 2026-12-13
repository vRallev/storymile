package software.ralf.storymile.library.episodes

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import assertk.assertions.isTrue
import kotlin.test.Test
import kotlinx.coroutines.test.runTest
import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.compose.ComposePresenter
import software.ralf.app.platform.presenter.compose.test
import software.ralf.storymile.episodedetails.testing.FakeEpisodeDetailsPresenterFactory
import software.ralf.storymile.library.LibraryEpisodesPresenter
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.PodcastEnclosure
import software.ralf.storymile.podcast.PodcastEpisode
import software.ralf.storymile.podcast.testing.FakeQueueRepository

class LibraryQueuePresenterImplTest {
  private val detailsFactory = FakeEpisodeDetailsPresenterFactory { DetailsModel(it.episodeKey) }

  @Test
  fun `removing the opened episode selects the first remaining entry`() = runTest {
    // These two entries collide if the feed URL and episode ID are joined with a separator.
    val first = episode("part#id")
    val middle = episode("id").copy(feedUrl = "${first.feedUrl}#part")
    val episodes = listOf(first, middle, episode("last"))
    episodes.indices.forEach { index ->
      val queue = FakeQueueRepository(episodes)
      val presenter = LibraryQueuePresenterImpl(queue, detailsFactory)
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
    val queue = FakeQueueRepository(listOf(episode))
    val presenter = LibraryQueuePresenterImpl(queue, detailsFactory)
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
  fun `loading and removing another feed preserve the opened episode`() = runTest {
    val first = episode("same-id")
    val second = first.copy(feedUrl = "https://example.test/other-feed")
    val queue = FakeQueueRepository(listOf(first, second))
    val presenter = LibraryQueuePresenterImpl(queue, detailsFactory)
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
    ComposePresenter<Unit, LibraryEpisodesPresenter.Model<LibraryEpisodeListPresenter.ListModel>> {
      present(it)
    }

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

  private data class DetailsModel(val episodeKey: EpisodeKey) : BaseModel
}
