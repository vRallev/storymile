package software.ralf.storymile.podcast

import assertk.assertThat
import assertk.assertions.isEqualTo
import kotlin.test.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import software.ralf.storymile.database.EpisodeProgressDatabase

class EpisodeProgressRepositoryImplTest {
  @Test
  fun `a backward seek is available before earlier writes finish`() = runTest {
    val episode =
      EpisodeSnapshot(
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
    val refreshed = episode.copy(episode = episode.episode.copy(id = "refreshed"))
    val start =
      EpisodeProgress(episodeId = LocalEpisodeId(1), position = Duration.ZERO, isCompleted = false)
    val first = start.copy(position = 12.seconds)
    val earlier = start.copy(position = 3.seconds)
    val allowFirst = CompletableDeferred<Unit>()
    val allowSecond = CompletableDeferred<Unit>()
    val writes = mutableListOf<EpisodeProgress>()
    val database =
      object : EpisodeProgressDatabase {
        override val queuedProgress = MutableStateFlow(mapOf(episode.episodeKey to start))

        override val storedProgress = MutableStateFlow(emptyMap<EpisodeKey, EpisodeProgress>())

        override suspend fun saveProgress(episode: EpisodeSnapshot, progress: EpisodeProgress) {
          if (progress == first) {
            allowFirst.await()
          } else {
            allowSecond.await()
          }
          writes += progress
          queuedProgress.value = mapOf(refreshed.episodeKey to progress)
        }
      }
    val repository: EpisodeProgressRepository =
      EpisodeProgressRepositoryImpl(database = lazy { database }, coroutineScope = backgroundScope)

    assertThat(repository.queuedProgress.filterNotNull().first()[episode.episodeKey])
      .isEqualTo(start)
    repository.saveProgress(episode = episode, progress = first)
    repository.saveProgress(episode = episode, progress = earlier)
    assertThat(repository.queuedProgress.value?.get(episode.episodeKey)).isEqualTo(earlier)

    allowFirst.complete(Unit)
    runCurrent()
    assertThat(writes).isEqualTo(listOf(first))
    assertThat(repository.progress(refreshed)).isEqualTo(earlier)
    allowSecond.complete(Unit)
    runCurrent()
    assertThat(writes).isEqualTo(listOf(first, earlier))
    assertThat(database.queuedProgress.value[refreshed.episodeKey]).isEqualTo(earlier)

    // A delayed observation must not undo the seek, even after the latest write was seen.
    database.queuedProgress.value = mapOf(refreshed.episodeKey to first)
    runCurrent()
    assertThat(repository.progress(refreshed)).isEqualTo(earlier)

    database.queuedProgress.value = emptyMap()
    runCurrent()
    database.queuedProgress.value = mapOf(refreshed.episodeKey to start)
    runCurrent()
    assertThat(repository.progress(refreshed)).isEqualTo(start)
  }
}
