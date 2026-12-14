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
      if (!state.hasOverrides) {
        state.stored
      } else {
        state.stored?.mapValues { (_, progress) -> state.latest[progress.episodeId] ?: progress }
      }
    }

  init {
    coroutineScope.launch {
      snapshot.subscriptionCount.first { it > 0 }
      changes.state.filterNotNull().collect { stored ->
        snapshot.update { it.withStored(stored) }
      }
    }
  }

  override fun saveProgress(episode: EpisodeSnapshot, progress: EpisodeProgress) {
    snapshot.update {
      if (it.latest[progress.episodeId] == progress) {
        it
      } else {
        it.copy(latest = it.latest + (progress.episodeId to progress), hasOverrides = true)
      }
    }
    changes.submit { database.value.saveProgress(episode = episode, progress = progress) }
  }

  private data class Snapshot(
    val stored: Map<EpisodeKey, EpisodeProgress>? = null,
    // Room can emit an older checkpoint while the next write is queued.
    val latest: Map<LocalEpisodeId, EpisodeProgress> = emptyMap(),
    val hasOverrides: Boolean = false,
  ) {
    fun withStored(stored: Map<EpisodeKey, EpisodeProgress>): Snapshot {
      if (latest.isEmpty()) {
        return Snapshot(stored = stored)
      }
      // Keep local checkpoints until their rows leave the queue in case Room emits an older
      // position later. Reuse the database map whenever it already includes all local changes.
      val retained = mutableMapOf<LocalEpisodeId, EpisodeProgress>()
      var needsOverlay = false
      for (progress in stored.values) {
        val local = latest[progress.episodeId]
        if (local != null) {
          retained[local.episodeId] = local
          if (local != progress) {
            needsOverlay = true
          }
          if (retained.size == latest.size) {
            break
          }
        }
      }
      return Snapshot(stored = stored, latest = retained, hasOverrides = needsOverlay)
    }
  }
}
