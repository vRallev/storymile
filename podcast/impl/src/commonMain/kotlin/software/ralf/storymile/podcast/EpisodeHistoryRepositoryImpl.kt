package software.ralf.storymile.podcast

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import software.ralf.storymile.database.EpisodeHistoryDatabase
import software.ralf.storymile.user.UserScope

/** Serializes playback starts and removals so a pending write cannot resurrect a removed entry. */
@Inject
@SingleIn(UserScope::class)
@ContributesBinding(UserScope::class)
class EpisodeHistoryRepositoryImpl(
  private val database: Lazy<EpisodeHistoryDatabase>,
  @ForScope(UserScope::class) coroutineScope: CoroutineScope,
) : EpisodeHistoryRepository {
  private val changes =
    UserDatabaseChanges(
      data = flow { emitAll(database.value.playedEpisodes) },
      coroutineScope = coroutineScope,
      readError = "Could not load listening history.",
      writeError = "Could not update listening history.",
    )

  override val episodes: StateFlow<List<PlayedEpisode>?> = changes.state

  override fun record(episode: EpisodeSnapshot, episodeId: LocalEpisodeId) {
    val lastPlayedAt = Clock.System.now()
    changes.submit {
      database.value.recordPlayback(
        episode = episode,
        episodeId = episodeId,
        lastPlayedAt = lastPlayedAt,
      )
    }
  }

  override fun remove(episodeId: LocalEpisodeId) {
    changes.submit { database.value.removeFromHistory(episodeId) }
  }
}
