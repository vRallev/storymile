package software.ralf.storymile.podcast

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import software.ralf.storymile.database.EpisodeProgressDatabase
import software.ralf.storymile.user.UserScope

@Inject
@SingleIn(UserScope::class)
@ContributesBinding(UserScope::class)
class EpisodeProgressRepositoryImpl(
  private val database: Lazy<EpisodeProgressDatabase>,
  @ForScope(UserScope::class) coroutineScope: CoroutineScope,
) : EpisodeProgressRepository {
  private val recent = MutableStateFlow(emptyMap<LocalEpisodeId, EpisodeProgress>())
  private val changes =
    UserDatabaseChanges(
      data =
        flow { emitAll(database.value.queuedProgress) }
          .onEach { stored ->
            val queuedIds = stored.values.mapTo(mutableSetOf()) { it.episodeId }
            recent.update { latest -> latest.filterKeys { it in queuedIds } }
          },
      coroutineScope = coroutineScope,
      readError = "Could not load episode progress.",
      writeError = "Could not save episode progress.",
    )

  override val queuedProgress: StateFlow<Map<Pair<String, String>, EpisodeProgress>?> =
    changes.state

  override fun progress(episode: QueuedEpisode): EpisodeProgress? {
    val stored = queuedProgress.value?.get(episode.feedUrl to episode.episode.id) ?: return null
    return recent.value[stored.episodeId] ?: stored
  }

  override fun saveProgress(episode: QueuedEpisode, progress: EpisodeProgress) {
    require(progress.positionMillis >= 0)
    recent.update { it + (progress.episodeId to progress) }
    changes.submit { database.value.saveProgress(episode = episode, progress = progress) }
  }
}
