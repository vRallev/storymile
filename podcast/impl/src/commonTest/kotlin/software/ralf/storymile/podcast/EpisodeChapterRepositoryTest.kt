package software.ralf.storymile.podcast

import app.cash.turbine.test
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import kotlin.test.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import software.ralf.storymile.http.HttpClient
import software.ralf.storymile.http.HttpResponse
import software.ralf.storymile.http.testing.FakeHttpClient
import software.ralf.storymile.storage.Storage
import software.ralf.storymile.storage.testing.FakeStorage

class EpisodeChapterRepositoryTest {
  private val url = "https://feed.test/chapters.json"
  private val entry =
    EpisodeSnapshot(
      feedUrl = "https://feed.test/show",
      podcastTitle = "Show",
      artworkUrl = null,
      episode =
        PodcastEpisode(
          id = "episode",
          title = "First",
          description = null,
          author = null,
          artworkUrl = null,
          publishedAt = null,
          duration = null,
          enclosure = PodcastEnclosure(url = "https://feed.test/audio", type = null, length = null),
          chaptersUrl = url,
        ),
    )
  private val intro = EpisodeChapter(title = "Intro", start = 0.seconds)
  private val document = """{"version":"1.2.0","chapters":[{"startTime":0,"title":"Intro"}]}"""

  private val notes =
    """
    <p>Show notes and links</p><b>Outline:</b><br />
    (00:00) &#8211; Intro<br />
    (02:26)&nbsp;Questions &amp; answers<br />
    (1:00:32) – Closing remarks<br />
    Subscribe for updates.
    """
      .trimIndent()

  @Test
  fun `a saved episode with only an HTML outline needs no network request`() = runTest {
    val client = FakeHttpClient()
    val episode = entry.copy(episode = entry.episode.copy(description = notes, chaptersUrl = null))
    val chapters = repository(client).chapters(episode)
    runCurrent()
    assertThat(chapters.value)
      .containsExactly(
        intro,
        EpisodeChapter(title = "Questions & answers", start = 146.seconds),
        EpisodeChapter(title = "Closing remarks", start = 3632.seconds),
      )
    assertThat(client.requestedUrls).isEmpty()
  }

  @Test
  fun `a linked chapter file takes precedence over a description outline`() = runTest {
    val client = FakeHttpClient(body = document)
    val episode = entry.copy(episode = entry.episode.copy(description = notes))
    repository(client).chapters(episode).test {
      assertThat(awaitItem()).isEmpty()
      assertThat(awaitItem()).containsExactly(intro)
      assertThat(client.requestedUrls).containsExactly(url)
    }
  }

  @Test
  fun `inline chapters take precedence without a remote fetch`() = runTest {
    val client = FakeHttpClient()
    val episode =
      entry.copy(episode = entry.episode.copy(chapters = listOf(intro), description = notes))
    repository(client).chapters(episode).test {
      assertThat(awaitItem()).containsExactly(intro)
      runCurrent()
      assertThat(client.requestedUrls).isEmpty()
    }
  }

  @Test
  fun `collectors share one lazy request for visible chapters in playback order`() = runTest {
    val body =
      """
      {"version":"1.2.0","chapters":[
        {"startTime":65.1259,"endTime":81,"img":"art.jpg","url":"javascript:bad"},
        {"startTime":65.125,"title":"Duplicate"},
        {"startTime":23,"toc":false,"title":"Hidden"},
        {"startTime":-1}, {"startTime":"NaN"}, {}, null,
        {"startTime":0,"title":" Intro ","endTime":-1}
      ]}
      """
    val client = FakeHttpClient { request ->
      if (request.url == url) {
        HttpResponse.Redirect(statusCode = 302, location = "/cdn/list")
      } else {
        HttpResponse.Success(body)
      }
    }
    val repository = repository(client)
    val chapters = repository.chapters(entry)
    runCurrent()
    assertThat(client.requestedUrls).isEmpty()
    chapters.test {
      assertThat(awaitItem()).isEmpty()
      val visible = awaitItem()
      assertThat(visible)
        .containsExactly(
          intro,
          EpisodeChapter(
            title = null,
            start = 65_125.milliseconds,
            end = 81.seconds,
            artworkUrl = "https://feed.test/cdn/art.jpg",
          ),
        )
      repository.chapters(entry).test {
        assertThat(awaitItem()).isEqualTo(visible)
        runCurrent()
      }
      assertThat(client.requestedUrls).containsExactly(url, "https://feed.test/cdn/list")
    }
  }

  @Test
  fun `cached chapters survive failed refreshes and stay tied to the episode and URL`() = runTest {
    val storage = FakeStorage()
    repository(FakeHttpClient(body = document), storage).chapters(entry).test {
      assertThat(awaitItem()).isEmpty()
      assertThat(awaitItem()).containsExactly(intro)
    }
    val offline = repository(FakeHttpClient { error("Offline") }, storage)
    offline.chapters(entry).test {
      assertThat(awaitItem()).isEmpty()
      assertThat(awaitItem()).containsExactly(intro)
      runCurrent()
      expectNoEvents()
    }
    val changed = entry.copy(episode = entry.episode.copy(chaptersUrl = "$url?v=2"))
    listOf(changed, entry.copy(feedUrl = "https://feed.test/another")).forEach {
      offline.chapters(it).test {
        assertThat(awaitItem()).isEmpty()
        runCurrent()
        expectNoEvents()
      }
    }
  }

  @Test
  fun `refresh keeps an unchanged cache file and persists publisher edits and removals`() =
    runTest {
      val storage = FakeStorage()
      suspend fun refresh(body: String): List<EpisodeChapter> {
        val client = FakeHttpClient(body = body)
        val chapters = repository(client = client, storage = storage).chapters(entry)
        chapters.test {
          runCurrent()
          cancelAndIgnoreRemainingEvents()
        }
        assertThat(client.requestedUrls).containsExactly(url)
        return chapters.value
      }

      assertThat(refresh(document)).containsExactly(intro)
      assertThat(refresh(document)).containsExactly(intro)
      assertThat(storage.writeCount).isEqualTo(1)

      val edited = document.replace(oldValue = "Intro", newValue = "Welcome")
      assertThat(refresh(edited)).containsExactly(intro.copy(title = "Welcome"))
      assertThat(storage.writeCount).isEqualTo(2)

      val empty = """{"chapters":[]}"""
      assertThat(refresh(empty)).isEmpty()
      assertThat(refresh(empty)).isEmpty()
      assertThat(storage.writeCount).isEqualTo(3)
    }

  @Test
  fun `selecting another episode cancels the previous load even with a collector`() = runTest {
    val client = FakeHttpClient(body = document)
    val barrier = CompletableDeferred<Unit>()
    val storage = FakeStorage().apply { readBarrier = barrier }
    val repository = repository(client, storage)
    repository.chapters(entry).test {
      assertThat(awaitItem()).isEmpty()
      runCurrent()
      assertThat(storage.readCount).isEqualTo(1)
      val other = entry.copy(episode = entry.episode.copy(chaptersUrl = null))
      assertThat(repository.chapters(other).value).isEmpty()
      runCurrent()
      barrier.complete(Unit)
      runCurrent()
      expectNoEvents()
      assertThat(client.requestedUrls).isEmpty()
    }
  }

  @Test
  fun `cache failures do not suppress publisher chapters`() = runTest {
    val storage =
      FakeStorage().apply {
        readFailure = IllegalStateException("Unreadable")
        writeFailure = IllegalStateException("Full")
      }
    repository(FakeHttpClient(body = document), storage).chapters(entry).test {
      assertThat(awaitItem()).isEmpty()
      assertThat(awaitItem()).containsExactly(intro)
    }
  }

  private fun TestScope.repository(
    client: HttpClient,
    storage: FakeStorage = FakeStorage(),
  ): EpisodeChapterRepository =
    EpisodeChapterRepositoryImpl(
      client = client,
      storage =
        object : Storage by storage {
          override val cache = storage.files
        },
      coroutineScope = backgroundScope,
    )
}
