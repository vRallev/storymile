package software.ralf.storymile.downloads

import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withContext
import software.ralf.app.platform.inject.metro.ContributesScoped
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.Scoped
import software.ralf.app.platform.scope.coroutine.MainCoroutineDispatcher
import software.ralf.app.platform.scope.coroutine.launch
import software.ralf.storymile.downloads.DownloadRepository.Status
import software.ralf.storymile.downloads.EpisodeTransfer.Result
import software.ralf.storymile.storage.Storage
import software.ralf.storymile.user.UserScope
import software.ralf.storymile.user.UserSession

/** Owns one background session per local profile. The repository still schedules every attempt. */
@SingleIn(UserScope::class)
@ContributesScoped(UserScope::class)
class IosBackgroundDownloads
internal constructor(
  profile: UserSession,
  @ForScope(UserScope::class) private val storage: Storage,
  @MainCoroutineDispatcher private val mainDispatcher: CoroutineDispatcher,
  private val files: EpisodeDownloadFiles,
  private val downloads: Lazy<DownloadRepository>,
  private val preferences: DownloadPreferences,
  private val gate: DownloadGate,
) : BackgroundEpisodeTransfer, Scoped {
  private val identifier = "${PREFIX}${profile.storageId}"
  private val ready = CompletableDeferred<IosDownloadSession?>()
  private val policy: IosDownloadPolicy
    get() = IosDownloadPolicy(gate.access.value, preferences.state.value)

  private val changes by lazy { merge(downloads.value.state, preferences.state, gate.access) }

  override fun onEnterScope(scope: Scope) {
    scope.launch {
      // In-memory profiles must continue to use their configured audio source. A directory creation
      // error indicates real storage. Recheck its capacity on every attempt, including retries.
      val inMemory =
        try {
          storage.noBackupFiles.path == null
        } catch (failure: CancellationException) {
          throw failure
        } catch (_: Exception) {
          false
        }
      if (inMemory) {
        ready.complete(null)
        return@launch
      }
      withContext(mainDispatcher) {
        var session: IosDownloadSession? = null
        try {
          // Recovery removes stale partials. Finish it before iOS can deliver any new files.
          downloads.value.state.first { !it.isLoading }
          preferences.state.first { it.isLoaded }
          session = IosDownloadSession(identifier, files) { policy }
          session.reconnect { eligibleRequests() }
          ready.complete(session)
          changes.collect { session.retain(eligibleRequests()) }
        } finally {
          // Profile deletion can also race startup, before a session delegate is attached.
          session?.close() ?: IosDownloadSession.cancel(identifier)
        }
      }
    }
  }

  override fun onExitScope() {
    ready.cancel()
  }

  override suspend fun download(
    downloadId: Long,
    url: String,
    onProgress: (Long, Long?) -> Unit,
  ): Result? {
    val session = ready.await() ?: return null
    return withContext(mainDispatcher) {
      var result: Result?
      do {
        // A preference change can require a new immutable native request. Recheck permission
        // immediately before starting it without consuming a network retry.
        changes.first {
          policy.canStart && downloadId in eligibleRequests()
        }
        result = session.download(downloadId, url, onProgress)
      } while (result == null)
      result
    }
  }

  /** Wait for delegate delivery and for the repository to commit the resulting files. */
  suspend fun awaitEvents(identifier: String) {
    if (identifier != this.identifier) {
      // UIKit may wake us for a profile that was retired just before process termination.
      if (identifier.startsWith(PREFIX)) {
        IosDownloadSession.cancel(identifier)
      }
      return
    }
    val completed = ready.await()?.awaitEvents() ?: return
    downloads.value.state.first { state ->
      state.downloads.none {
        it.id in completed && (it.status == Status.Pending || it.status is Status.Downloading)
      }
    }
  }

  /** The first network update and the scheduler can both arrive after task restoration. */
  private fun eligibleRequests(): Set<Long> {
    val current = policy
    return downloads.value.state.value.downloads.mapNotNullTo(mutableSetOf()) { request ->
      request.id.takeIf { current.canRestore(request.automatic, request.status) }
    }
  }

  private companion object {
    const val PREFIX = "software.ralf.storymile.downloads."
  }

  /** Lets UIKit reconnect to the selected profile without creating a separate session. */
  @ContributesTo(UserScope::class)
  interface Graph {
    val backgroundDownloads: IosBackgroundDownloads
  }
}
