package software.ralf.storymile.podcast

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import software.ralf.storymile.database.EpisodeQueueDatabase
import software.ralf.storymile.user.UserScope

@Inject
@SingleIn(UserScope::class)
@ContributesBinding(UserScope::class)
class QueueRepositoryImpl(
  private val database: Lazy<EpisodeQueueDatabase>,
  @ForScope(UserScope::class) coroutineScope: CoroutineScope,
) : QueueRepository {
  private val changes =
    UserDatabaseChanges(
      data = flow { emitAll(database.value.queuedEpisodes) },
      coroutineScope = coroutineScope,
      readError = "Could not load the episode queue.",
      writeError = "Could not update the episode queue.",
    )

  override val episodes: StateFlow<List<EpisodeSnapshot>?> = changes.state

  override fun save(episode: EpisodeSnapshot, atFront: Boolean) {
    changes.submit { database.value.enqueue(episode = episode, atFront = atFront) }
  }

  override fun playNext(episode: EpisodeSnapshot, current: EpisodeSnapshot?) {
    changes.submit { database.value.enqueueNext(episode = episode, current = current?.episodeKey) }
  }

  override fun remove(episode: EpisodeSnapshot, reason: QueueRepository.RemovalReason) {
    changes.submit {
      database.value.removeFromQueue(episode.episodeKey, reason)
    }
  }

  override fun removeWithUndo(episode: EpisodeSnapshot, onRemoved: (undo: () -> Unit) -> Unit) {
    changes.submit {
      val position = database.value.removeFromQueue(episode.episodeKey) ?: return@submit
      onRemoved {
        changes.submit { database.value.enqueue(episode = episode, preferredPosition = position) }
      }
    }
  }

  override fun move(episode: EpisodeSnapshot, target: EpisodeSnapshot) {
    changes.submit {
      database.value.moveInQueue(episode = episode.episodeKey, target = target.episodeKey)
    }
  }
}
