package software.ralf.storymile.downloads

import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.StringKey
import dev.zacsweers.metro.binding
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import software.ralf.storymile.user.UserScope
import software.ralf.storymile.workers.Worker

/**
 * Keep the profile alive while its repository transfers episodes. Never start a second transfer.
 */
@Inject
@ContributesIntoMap(UserScope::class, binding = binding<@ForScope(UserScope::class) Worker>())
@StringKey(DownloadWorker.KEY)
class DownloadWorker(private val downloads: DownloadWorkState) : Worker {
  override suspend fun run(): Worker.Result =
    downloads.state
      .map { work ->
        when {
          work == null -> Worker.Result.RETRY
          work.request == null -> Worker.Result.SUCCESS
          work.progress == null -> Worker.Result.RETRY
          else -> null
        }
      }
      .distinctUntilChanged()
      .mapLatest { result ->
        // Allow time to restore the profile and verify the default route. Active progress cancels
        // this timeout and holds the worker until the repository finishes or loses its route.
        if (result == Worker.Result.RETRY) {
          delay(15.seconds)
        }
        result
      }
      .filterNotNull()
      .first()

  companion object {
    /** Stable across process restarts. The scheduler adds the profile identity. */
    internal const val KEY = "episode-downloads"
  }
}
