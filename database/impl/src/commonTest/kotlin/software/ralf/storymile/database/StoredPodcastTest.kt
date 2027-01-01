package software.ralf.storymile.database

import assertk.assertThat
import assertk.assertions.containsExactly
import kotlin.test.Test
import software.ralf.storymile.podcast.PodcastEnclosure

class StoredPodcastTest {
  @Test
  fun `feed positions restore the show order and omit retained rows`() {
    assertThat(episodeIds(2, null, 0, 1)).containsExactly("2", "3", "0")
  }

  @Test
  fun `tied and out-of-range positions preserve stable feed order`() {
    assertThat(episodeIds(1, 0, 1)).containsExactly("1", "0", "2")
    assertThat(episodeIds(10, null, 5)).containsExactly("2", "0")
  }

  private fun episodeIds(vararg positions: Int?): List<String> {
    val show =
      ShowEntity(
        feedUrl = "feed",
        title = "Show",
        description = null,
        author = null,
        artworkUrl = null,
        link = null,
      )
    val episodes = positions.mapIndexed { index, position ->
      EpisodeEntity(
        showId = show.id,
        sourceEpisodeId = index.toString(),
        feedPosition = position,
        title = "Episode $index",
        description = null,
        author = null,
        artworkUrl = null,
        publishedAt = null,
        durationMillis = null,
        enclosure = PodcastEnclosure(url = "audio-$index", type = null, length = null),
        chaptersUrl = null,
        chaptersJson = null,
        link = null,
      )
    }
    return StoredPodcast(show = show, episodes = episodes).toPodcast().episodes.map { it.id }
  }
}
