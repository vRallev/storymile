package software.ralf.storymile.downloads

import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import software.ralf.storymile.user.UserScope

/** Share one snapshot of eligible transfers across scheduling, permissions and progress. */
@Inject
@SingleIn(UserScope::class)
class DownloadWorkState(
  repository: DownloadRepository,
  gate: DownloadGate,
  preferences: DownloadPreferences,
  @ForScope(UserScope::class) scope: CoroutineScope,
) {
  /** Null keeps persisted work intact until the profile finishes loading. */
  internal val state =
    combine(repository.state, gate.access, preferences.state) { downloads, access, policy ->
        DownloadWork.from(downloads = downloads, access = access, preferences = policy)
      }
      .stateIn(scope = scope, started = SharingStarted.Eagerly, initialValue = null)
}
