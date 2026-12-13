package software.ralf.storymile.library.episodes

import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import kotlin.test.Test
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.compose.ComposePresenter
import software.ralf.app.platform.presenter.compose.test
import software.ralf.storymile.episodedetails.testing.FakeEpisodeDetailsPresenterFactory
import software.ralf.storymile.library.LibraryEpisodesPresenter
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.LocalEpisodeId
import software.ralf.storymile.podcast.PlayedEpisode
import software.ralf.storymile.podcast.PodcastEnclosure
import software.ralf.storymile.podcast.PodcastEpisode
import software.ralf.storymile.podcast.testing.FakeEpisodeHistoryRepository

class LibraryHistoryPresenterImplTest {
  @Test
  fun `loading is distinct from empty and deleting the selected episode clears its details`() =
    runTest {
      val history = FakeEpisodeHistoryRepository(initial = null)
      val presenter: LibraryHistoryPresenterImpl =
        LibraryHistoryPresenterImpl(
          history = history,
          episodeDetailsFactory = FakeEpisodeDetailsPresenterFactory { Details(it.episode.title) },
        )
      val newer = episode(2)
      val older = episode(1)

      val models =
        ComposePresenter<
          Unit,
          LibraryEpisodesPresenter.Model<LibraryHistoryPresenterImpl.ListModel>,
        > {
          presenter.present(it)
        }
      models.test(this) {
        val loading = awaitItem()
        assertThat(loading.isEmpty).isFalse()
        assertThat(loading.list.episodes).isNull()

        history.load(listOf(newer, older))
        val list = awaitItem()
        assertThat(list.list.episodes?.map { it.episodeId })
          .isEqualTo(listOf(newer.episodeId, older.episodeId))
        assertThat(list.list.preview).isEqualTo(Details(newer.snapshot.episode.title))
        assertThat(list.openedEpisode).isNull()

        list.list.onSelect(older.episodeId)
        assertThat(awaitItem().openedEpisode).isEqualTo(Details(older.snapshot.episode.title))

        // A feed update changes the GUID while the local selection stays open.
        val revised = older.snapshot.episode.copy(id = "revised-guid", title = "Revised")
        val updated = older.copy(snapshot = older.snapshot.copy(episode = revised))
        history.load(listOf(newer, updated))
        val refreshed = awaitItem()
        assertThat(refreshed.openedEpisode).isEqualTo(Details("Revised"))
        refreshed.list.onRemove(older.episodeId)
        val removed = awaitItem()
        assertThat(removed.openedEpisode).isNull()
        assertThat(removed.list.preview).isEqualTo(Details(newer.snapshot.episode.title))

        removed.list.onRemove(newer.episodeId)
        // Popping the deleted destination can emit an intermediate list model.
        var empty = awaitItem()
        while (!empty.isEmpty) {
          empty = awaitItem()
        }
        assertThat(empty.list.episodes).isNotNull().isEmpty()
        assertThat(empty.list.preview).isNull()
      }
    }

  private fun episode(number: Long) =
    PlayedEpisode(
      episodeId = LocalEpisodeId(number),
      lastPlayedAt = Instant.fromEpochSeconds(number),
      snapshot =
        EpisodeSnapshot(
          feedUrl = "https://example.com/feed",
          podcastTitle = "Show",
          artworkUrl = null,
          episode =
            PodcastEpisode(
              id = "episode-$number",
              title = "Episode $number",
              description = null,
              author = null,
              artworkUrl = null,
              publishedAt = null,
              duration = null,
              enclosure =
                PodcastEnclosure(
                  url = "https://example.com/$number.mp3",
                  type = null,
                  length = null,
                ),
            ),
        ),
    )

  private data class Details(val title: String) : BaseModel
}
