package software.ralf.storymile.database

import app.cash.turbine.test
import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import kotlin.test.Test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

class EpisodeQueueDatabaseTest {
  @Test
  fun `removing the last queue entry clears stale metadata for its entire show`() = runTest {
    val platform: DatabasePlatform = PlatformDatabase()
    val room = platform.open(path = null, coroutineContext = Dispatchers.Default)
    try {
      val podcast = DatabaseFixture.podcast()
      val queued = podcast.snapshot(podcast.episodes.first())
      val stale = podcast.snapshot(podcast.episodes.last())
      room.enqueue(queued = queued, position = null)
      room.enqueue(queued = stale, position = null)
      // Leave an episode row that no longer has a feed position, queue entry, or save.
      val showId = checkNotNull(room.podcasts.findShowId(podcast.feedUrl))
      room.queue.delete(showId = showId, sourceEpisodeId = stale.episode.id)

      room.removeFromQueue(queued.episodeKey)
      val updated =
        stale.copy(
          podcastTitle = "New show title",
          episode = stale.episode.copy(title = "New episode title"),
        )
      room.enqueue(queued = updated, position = null)
      assertThat(room.queue.observe().first().single().toSnapshot()).isEqualTo(updated)
    } finally {
      platform.close(room)
    }
  }

  @Test
  fun `the queue keeps insertion order independently of followed shows`() = runTest {
    DatabaseFixture().use { database ->
      val podcast = DatabaseFixture.podcast()
      val first = podcast.snapshot(podcast.episodes.first())
      val second = podcast.snapshot(podcast.episodes.last())
      val other = first.copy(feedUrl = "https://feeds.test/other.xml")
      queue.queuedEpisodes.test {
        assertThat(awaitItem()).isEmpty()

        queue.enqueue(first)
        assertThat(awaitItem()).isEqualTo(listOf(first))

        queue.enqueue(second)
        assertThat(awaitItem()).isEqualTo(listOf(first, second))

        queue.enqueue(first.copy(podcastTitle = "Duplicate"))
        queue.enqueue(other)
        assertThat(awaitItem()).isEqualTo(listOf(first, second, other))
        assertThat(database.podcasts.first()).isEmpty()

        database.insert(podcast)
        database.delete(podcast.feedUrl)
        assertThat(queue.queuedEpisodes.first()).isEqualTo(listOf(first, second, other))

        queue.removeFromQueue(first.episodeKey)
        assertThat(awaitItem()).isEqualTo(listOf(second, other))

        queue.enqueue(first)
        assertThat(awaitItem()).isEqualTo(listOf(second, other, first))
      }
    }
  }

  @Test
  fun `inserting at the front preserves the positions of already queued episodes`() = runTest {
    DatabaseFixture().use {
      val podcast = DatabaseFixture.podcast()
      val first = podcast.snapshot(podcast.episodes.first())
      val second = first.copy(feedUrl = "https://feeds.test/second.xml")
      val third = first.copy(feedUrl = "https://feeds.test/third.xml")

      queue.enqueue(episode = first, atFront = true)
      queue.enqueue(episode = second, atFront = true)
      queue.enqueue(episode = third, atFront = true)
      queue.enqueue(episode = first.copy(podcastTitle = "Updated"), atFront = true)

      assertThat(queue.queuedEpisodes.first()).isEqualTo(listOf(third, second, first))
    }
  }

  @Test
  fun `play next inserts after the selection and moves rows from either side without losing downloads`() =
    runTest {
      DatabaseFixture().use {
        val podcast = DatabaseFixture.podcast()
        val current = podcast.snapshot(podcast.episodes.first())
        val earlier = podcast.snapshot(podcast.episodes.last())
        val later = current.copy(feedUrl = "https://feeds.test/later.xml")
        val added = current.copy(feedUrl = "https://feeds.test/added.xml")
        listOf(earlier, current, later).forEach { queue.enqueue(it) }
        val downloadId = downloadDatabase.requestDownload(earlier, EpisodeDownload.Origin.MANUAL)

        queue.queuedEpisodes.test {
          assertThat(awaitItem()).isEqualTo(listOf(earlier, current, later))
          queue.enqueueNext(episode = added, current = current.episodeKey)
          assertThat(awaitItem()).isEqualTo(listOf(earlier, current, added, later))

          queue.enqueueNext(episode = earlier, current = current.episodeKey)
          assertThat(awaitItem()).isEqualTo(listOf(current, earlier, added, later))
          assertThat(downloadDatabase.downloads.first().single().downloadId).isEqualTo(downloadId)

          queue.enqueueNext(episode = later, current = current.episodeKey)
          assertThat(awaitItem()).isEqualTo(listOf(current, later, earlier, added))
        }
      }
    }

  @Test
  fun `play next handles an empty queue and ignores stale or repeated selections`() = runTest {
    DatabaseFixture().use {
      val podcast = DatabaseFixture.podcast()
      val first = podcast.snapshot(podcast.episodes.first())
      val second = podcast.snapshot(podcast.episodes.last())
      val other = first.copy(feedUrl = "https://feeds.test/other.xml")

      queue.enqueueNext(episode = first, current = null)
      queue.enqueueNext(episode = second, current = first.episodeKey)
      queue.enqueueNext(episode = second, current = first.episodeKey)
      queue.enqueueNext(episode = first, current = first.episodeKey)
      queue.enqueueNext(episode = first, current = second.episodeKey)
      queue.enqueueNext(episode = other, current = null)
      assertThat(queue.queuedEpisodes.first()).isEqualTo(listOf(first, second))

      queue.removeFromQueue(first.episodeKey)
      queue.enqueueNext(episode = other, current = first.episodeKey)
      assertThat(queue.queuedEpisodes.first()).isEqualTo(listOf(second))
    }
  }

  @Test
  fun `restoring an episode reuses its position when free and appends when occupied`() = runTest {
    DatabaseFixture().use {
      val podcast = DatabaseFixture.podcast()
      val first = podcast.snapshot(podcast.episodes.first())
      val second = first.copy(feedUrl = "https://feeds.test/second.xml")
      val removed = first.copy(feedUrl = "https://feeds.test/removed.xml")
      val last = first.copy(feedUrl = "https://feeds.test/last.xml")
      listOf(first, second, removed, last).forEach { queue.enqueue(it) }

      val position =
        checkNotNull(
          queue.removeFromQueue(removed.episodeKey),
        )
      assertThat(queue.removeFromQueue(removed.episodeKey)).isNull()
      val freePosition = checkNotNull(queue.removeFromQueue(second.episodeKey))

      queue.enqueue(episode = removed, preferredPosition = position)
      assertThat(queue.queuedEpisodes.first()).isEqualTo(listOf(first, removed, last))

      queue.removeFromQueue(removed.episodeKey)
      queue.moveInQueue(episode = first.episodeKey, target = last.episodeKey)
      queue.enqueue(episode = removed, preferredPosition = position)
      assertThat(queue.queuedEpisodes.first()).isEqualTo(listOf(last, first, removed))

      queue.enqueue(episode = removed, preferredPosition = freePosition)
      assertThat(queue.queuedEpisodes.first()).isEqualTo(listOf(last, first, removed))
    }
  }

  @Test
  fun `queued episodes share feed metadata and survive leaving the current feed`() = runTest {
    DatabaseFixture().use { database ->
      val podcast = DatabaseFixture.podcast()
      val episode = podcast.episodes.first()
      val original = podcast.snapshot(episode)
      queue.enqueue(original)

      queue.queuedEpisodes.test {
        assertThat(awaitItem()).isEqualTo(listOf(original))

        val updatedEpisode =
          episode.copy(
            title = "Updated episode",
            enclosure = episode.enclosure.copy(url = "https://media.test/updated.mp3"),
          )
        val followed =
          podcast.copy(
            title = "Updated show",
            episodes = listOf(updatedEpisode) + podcast.episodes.drop(1),
          )
        database.insert(followed)
        val updated = followed.snapshot(updatedEpisode)
        assertThat(awaitItem()).isEqualTo(listOf(updated))
        assertThat(database.podcasts.first()).isEqualTo(listOf(followed))

        val withoutQueuedEpisode = followed.copy(episodes = followed.episodes.drop(1))
        database.insert(withoutQueuedEpisode)
        assertThat(database.podcasts.first()).isEqualTo(listOf(withoutQueuedEpisode))
        assertThat(queue.queuedEpisodes.first()).isEqualTo(listOf(updated))

        database.delete(followed.feedUrl)
        assertThat(database.podcasts.first()).isEmpty()
        assertThat(queue.queuedEpisodes.first()).isEqualTo(listOf(updated))

        val returnedEpisode =
          updatedEpisode.copy(id = "updated-source-id", title = "Episode listed again")
        val followedAgain = followed.copy(episodes = listOf(returnedEpisode))
        database.insert(followedAgain)
        assertThat(awaitItem())
          .isEqualTo(
            listOf(
              followedAgain.snapshot(returnedEpisode),
            ),
          )
        assertThat(database.podcasts.first()).isEqualTo(listOf(followedAgain))
      }
    }
  }

  @Test
  fun `a shared media URL does not transfer a queue entry to a new episode ID`() = runTest {
    DatabaseFixture().use { database ->
      val podcast = DatabaseFixture.podcast()
      val first = podcast.episodes.first()
      val second = first.copy(id = "second-id", title = "Another episode")
      val queued = podcast.snapshot(first)
      database.insert(podcast.copy(episodes = listOf(first, second)))
      queue.enqueue(queued)

      val replacement = podcast.copy(episodes = listOf(first.copy(id = "new-id")))
      database.insert(replacement)

      assertThat(database.podcasts.first()).isEqualTo(listOf(replacement))
      assertThat(queue.queuedEpisodes.first()).isEqualTo(listOf(queued))
    }
  }

  @Test
  fun `a move uses both entry identities and shifts only the intervening episodes`() = runTest {
    DatabaseFixture().use {
      val podcast = DatabaseFixture.podcast()
      val first = podcast.snapshot(podcast.episodes.first())
      val removed = podcast.snapshot(podcast.episodes.last())
      val middle = first.copy(feedUrl = "https://feeds.test/middle.xml")
      val last = first.copy(feedUrl = "https://feeds.test/last.xml")
      listOf(first, removed, middle, last).forEach { queue.enqueue(it) }
      queue.removeFromQueue(removed.episodeKey)

      queue.queuedEpisodes.test {
        assertThat(awaitItem()).isEqualTo(listOf(first, middle, last))

        queue.moveInQueue(episode = last.episodeKey, target = first.episodeKey)
        assertThat(awaitItem()).isEqualTo(listOf(last, first, middle))

        queue.moveInQueue(episode = last.episodeKey, target = first.episodeKey)
        assertThat(awaitItem()).isEqualTo(listOf(first, last, middle))

        queue.moveInQueue(episode = first.episodeKey, target = removed.episodeKey)
        assertThat(queue.queuedEpisodes.first()).isEqualTo(listOf(first, last, middle))

        queue.enqueue(removed)
        assertThat(awaitItem()).isEqualTo(listOf(first, last, middle, removed))
      }
    }
  }
}
