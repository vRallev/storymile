package software.ralf.storymile.player

import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import software.ralf.storymile.podcast.LocalEpisodeId
import software.ralf.storymile.user.UserScope

/** Publishes episode starts for this profile, including starts while audio is preparing. */
@Inject
@SingleIn(UserScope::class)
class PlaybackUpdates {
  /** Replays the latest start to late collectors. Slow collectors can skip superseded starts. */
  internal val episodeStarts: SharedFlow<LocalEpisodeId>
    field =
      MutableSharedFlow<LocalEpisodeId>(replay = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

  /** Publishes each accepted start, including a new start for the same episode. */
  internal fun episodeStarted(id: LocalEpisodeId) {
    episodeStarts.tryEmit(id)
  }
}
