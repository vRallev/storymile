package software.ralf.storymile.podcast

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import kotlin.time.Duration.Companion.minutes
import software.ralf.storymile.http.HttpResponse

/** Supplies local episode metadata without fetching feeds or artwork. */
@ContributesBinding(
  AppScope::class,
  replaces = [RssPodcastFeedService::class, PodcastFeedServiceImpl::class],
)
class TestPodcastFeedService : PodcastFeedService {
  override suspend fun load(feedUrl: String): HttpResponse<PodcastFeed> {
    val show = feedUrl.substringAfterLast('/')
    val title =
      when (show) {
        "quiet-current" -> "The Quiet Current"
        "field-notes" -> "Field Notes"
        else -> "Small Wonders"
      }
    return HttpResponse.Success(
      data =
        PodcastFeed(
          feedUrl = feedUrl,
          title = title,
          description = null,
          author = null,
          artworkUrl = null,
          link = null,
          episodes =
            List(3) { index ->
              PodcastEpisode(
                id = "$index",
                link = "https://shows.test/$show/${index + 1}",
                title = "$title episode ${index + 1}",
                description =
                  "<p>Explore the stories behind $title.</p><p>Hear new ideas and perspectives in this episode.</p>",
                author = "A storyteller",
                artworkUrl = null,
                publishedAt = "Sun, 18 Oct 2026 08:00:00 GMT",
                duration = 30.minutes,
                enclosure =
                  PodcastEnclosure(
                    url = "https://audio.test/$index.mp3",
                    type = "audio/mpeg",
                    length = null,
                  ),
              )
            },
        ),
    )
  }
}
