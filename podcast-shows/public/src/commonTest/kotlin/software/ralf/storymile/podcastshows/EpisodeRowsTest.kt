package software.ralf.storymile.podcastshows

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isSameInstanceAs
import kotlin.test.Test
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.PodcastEnclosure
import software.ralf.storymile.podcast.PodcastEpisode
import software.ralf.storymile.podcast.PodcastFeed

class EpisodeRowsTest {
  @Test
  fun `reading rows out of order preserves the subscription and original episode actions`() {
    val episodes = mutableListOf(episode("first"), episode("second"), episode("third"))
    val feed =
      PodcastFeed(
        feedUrl = "https://example.org/redirect",
        title = "Show",
        description = null,
        author = null,
        artworkUrl = "https://example.org/art",
        link = null,
        episodes = episodes,
      )
    val original = "https://example.org/feed"
    val second = feed.snapshot(episode = episodes[1], feedUrl = original)
    var selected: EpisodeSnapshot? = null
    var played: EpisodeSnapshot? = null
    val rows =
      feed.episodeRows(
        feedUrl = original,
        limit = 2,
        onPlay = { played = it },
        onSelect = { selected = it },
      )

    episodes.clear()
    val last = rows.last()
    last.onClick()
    rows[1].onPlay()

    assertThat(selected).isEqualTo(second)
    assertThat(played).isEqualTo(second)
    assertThat(rows[1]).isSameInstanceAs(last)
    assertThat(rows.map { it.details.episode.id }).isEqualTo(listOf("first", "second"))
  }

  private fun episode(id: String) =
    PodcastEpisode(
      id = id,
      title = id,
      description = null,
      author = null,
      artworkUrl = null,
      publishedAt = null,
      duration = null,
      enclosure = PodcastEnclosure(url = "https://example.org/$id.mp3", type = null, length = null),
    )
}
