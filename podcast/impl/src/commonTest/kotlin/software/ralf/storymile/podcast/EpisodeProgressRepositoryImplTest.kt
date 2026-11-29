package software.ralf.storymile.podcast

import assertk.assertThat
import assertk.assertions.isEqualTo
import kotlin.test.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import software.ralf.storymile.database.EpisodeProgressDatabase

class EpisodeProgressRepositoryImplTest {
  @Test
  fun `a backward seek is available before earlier writes finish`() = runTest {
    val episode =
      QueuedEpisode(
        feedUrl = "feed",
        podcastTitle = "Podcast",
        artworkUrl = null,
        episode =
          PodcastEpisode(
            id = "episode",
            title = "Episode",
            description = null,
            author = null,
            artworkUrl = null,
            publishedAt = null,
            duration = null,
            enclosure = PodcastEnclosure(url = "audio", type = null, length = null),
          ),
      )
    val key = episode.feedUrl to episode.episode.id
    val start =
      EpisodeProgress(episodeId = LocalEpisodeId(1), position = 0.milliseconds, isCompleted = false)
    val first = start.copy(position = 12_000.milliseconds)
    val earlier = start.copy(position = 3_000.milliseconds)
    val allowWrites = CompletableDeferred<Unit>()
    val writes = mutableListOf<EpisodeProgress>()
    val database =
      object : EpisodeProgressDatabase {
        override val queuedProgress = MutableStateFlow(mapOf(key to start))

        override suspend fun saveProgress(episode: QueuedEpisode, progress: EpisodeProgress) {
          allowWrites.await()
          writes += progress
          queuedProgress.value = mapOf(key to progress)
        }
      }
    val repository: EpisodeProgressRepository =
      EpisodeProgressRepositoryImpl(database = lazy { database }, coroutineScope = backgroundScope)

    assertThat(repository.queuedProgress.filterNotNull().first()[episode.episodeKey])
      .isEqualTo(start)
    repository.saveProgress(episode = episode, progress = first)
    repository.saveProgress(episode = episode, progress = earlier)
    assertThat(repository.progress(episode)).isEqualTo(earlier)
    allowWrites.complete(Unit)
    repository.queuedProgress.first { it?.get(episode.episodeKey) == earlier }
    assertThat(writes.toList()).isEqualTo(listOf(first, earlier))
  }
}
