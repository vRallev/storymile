package software.ralf.storymile.podcast

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import software.ralf.storymile.database.EpisodeProgressDatabase
import software.ralf.storymile.user.UserScope
import software.ralf.storymile.util.mapStateFlow

@Inject
@SingleIn(UserScope::class)
@ContributesBinding(UserScope::class)
class EpisodeProgressRepositoryImpl(
  private val database: Lazy<EpisodeProgressDatabase>,
  @ForScope(UserScope::class) coroutineScope: CoroutineScope,
) : EpisodeProgressRepository {
  private val snapshot = MutableStateFlow(Snapshot())
  private val changes =
    UserDatabaseChanges(
      data = flow { emitAll(database.value.queuedProgress) },
      coroutineScope = coroutineScope,
      readError = "Could not load episode progress.",
      writeError = "Could not save episode progress.",
    )

  override val queuedProgress: StateFlow<Map<EpisodeKey, EpisodeProgress>?> =
    snapshot.mapStateFlow { state ->
      // Before the first local checkpoint, the database map is already the complete result.
      if (state.latest.isEmpty()) {
        state.stored
      } else {
        state.stored?.mapValues { (_, progress) -> state.latest[progress.episodeId] ?: progress }
      }
    }

  init {
    coroutineScope.launch {
      snapshot.subscriptionCount.first { it > 0 }
      changes.state.filterNotNull().collect { stored ->
        snapshot.update {
          if (it.latest.isEmpty()) {
            Snapshot(stored = stored)
          } else {
            // Only local checkpoints need reconciliation when episodes leave the queue.
            val queuedIds = stored.values.mapTo(mutableSetOf()) { progress -> progress.episodeId }
            Snapshot(stored = stored, latest = it.latest.filterKeys { id -> id in queuedIds })
          }
        }
      }
    }
  }

  override fun saveProgress(episode: EpisodeSnapshot, progress: EpisodeProgress) {
    snapshot.update { it.copy(latest = it.latest + (progress.episodeId to progress)) }
    changes.submit { database.value.saveProgress(episode = episode, progress = progress) }
  }

  private data class Snapshot(
    val stored: Map<EpisodeKey, EpisodeProgress>? = null,
    // Room can emit an older checkpoint while the next write is queued.
    val latest: Map<LocalEpisodeId, EpisodeProgress> = emptyMap(),
  )
}
