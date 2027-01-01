package software.ralf.storymile.mediacontrols

import assertk.assertThat
import assertk.assertions.doesNotContain
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import kotlin.test.Test
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import software.ralf.storymile.downloads.DownloadRepository
import software.ralf.storymile.downloads.DownloadRepository.Status
import software.ralf.storymile.player.Player
import software.ralf.storymile.player.testing.PreviewTestPlayer
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.PodcastFeed

class CarLibraryTest {
  private val episodes = PreviewTestPlayer().apply { showPreview() }.state.value.queuedEpisodes
  private val first = episodes.first()
  private val player = MutableStateFlow(Player.State())
  private val queue = MutableStateFlow<List<EpisodeSnapshot>?>(emptyList())
  private val downloads = MutableStateFlow(DownloadRepository.State(isLoading = false))
  private val saved = MutableStateFlow<List<EpisodeSnapshot>?>(emptyList())
  private val shows = MutableStateFlow<List<PodcastFeed>?>(emptyList())
  private val library = library("12345")

  @Test
  fun `an empty voice request waits for the queue and resumes the selected episode`() = runTest {
    queue.value = null
    val result = async(start = CoroutineStart.UNDISPATCHED) { library.search(" ") }
    assertThat(result.isCompleted).isFalse()
    queue.value = episodes
    yield()
    assertThat(result.isCompleted).isFalse()
    player.value = Player.State(episode = episodes[2])
    assertThat(result.await()).isEqualTo(listOf(episodes[2]))
  }

  @Test
  fun `an empty voice request falls back to the queue head when restoration stalls`() = runTest {
    queue.value = episodes
    assertThat(library.search("")).isEqualTo(listOf(first))
  }

  @Test
  fun `episode ids distinguish feeds and profiles and expire when the last copy is removed`() =
    runTest {
      val other = first.copy(feedUrl = "https://other.example.com/feed.xml")
      queue.value = listOf(other)
      saved.value = listOf(first)
      val id = library.mediaId(first)

      assertThat(id).doesNotContain(first.feedUrl)
      assertThat(library("12345").find(id)).isEqualTo(first)
      assertThat(library("98765").find(id)).isNull()
      saved.value = emptyList()
      assertThat(library.find(id)).isNull()
    }

  @Test
  fun `only finished downloads can be played offline`() = runTest {
    val pending =
      DownloadRepository.Download(
        id = 1,
        episode = first,
        automatic = false,
        status = Status.Pending,
      )
    downloads.value = DownloadRepository.State(downloads = listOf(pending), isLoading = false)
    assertThat(library.downloaded.first()).isEmpty()
    assertThat(library.find(library.mediaId(first))).isNull()

    val complete = pending.copy(status = Status.Complete(byteCount = 42))
    downloads.value = downloads.value.copy(downloads = listOf(complete))
    assertThat(library.downloaded.first()).isEqualTo(listOf(first))
    assertThat(library.find(library.mediaId(first))).isEqualTo(first)
  }

  @Test
  fun `show search keeps queue order without duplicates and exact titles win`() = runTest {
    queue.value = listOf(episodes[1], first)
    saved.value = listOf(first)
    shows.value = listOf(feed(episodes))
    assertThat(library.search("  QUIET CURRENT "))
      .isEqualTo(listOf(episodes[1], first) + episodes.drop(2))
    assertThat(library.search("no matches")).isEmpty()

    val exact = first.copy(episode = first.episode.copy(id = "different", title = "Quiet Current"))
    saved.value = listOf(exact)
    assertThat(library.search("Quiet Current").first()).isEqualTo(exact)
  }

  @Test
  fun `a long menu keeps the current episode and voice can play episodes outside that menu`() =
    runTest {
      val longList =
        List(150) { i -> first.copy(episode = first.episode.copy(id = "$i", title = "Episode $i")) }
      player.value = Player.State(episode = longList.last())
      shows.value = listOf(feed(longList))

      val menu = library.visible(longList)
      assertThat(menu.size).isEqualTo(100)
      assertThat(menu.last()).isEqualTo(longList.last())
      val match = library.search("Episode 121").single()
      assertThat(library.find(library.mediaId(match))).isEqualTo(longList[121])
    }

  private fun library(storageId: String) =
    CarLibrary(
      storageId = storageId,
      player = player,
      queue = queue,
      downloads = downloads,
      shows = shows,
      saved = saved,
    )

  private fun feed(items: List<EpisodeSnapshot>) =
    PodcastFeed(
      feedUrl = first.feedUrl,
      title = first.podcastTitle,
      description = null,
      author = null,
      artworkUrl = first.artworkUrl,
      link = null,
      episodes = items.map { it.episode },
    )
}
