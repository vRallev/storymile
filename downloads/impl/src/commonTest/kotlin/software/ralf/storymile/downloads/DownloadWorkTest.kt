package software.ralf.storymile.downloads

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isTrue
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import software.ralf.app.platform.scope.runTestWithScope
import software.ralf.storymile.downloads.DownloadGate.Access
import software.ralf.storymile.downloads.DownloadRepository.Download
import software.ralf.storymile.downloads.DownloadRepository.State
import software.ralf.storymile.downloads.DownloadRepository.Status
import software.ralf.storymile.downloads.testing.FakeDownloadGate
import software.ralf.storymile.downloads.testing.FakeDownloadRepository
import software.ralf.storymile.permissions.Permission
import software.ralf.storymile.permissions.PermissionRepository
import software.ralf.storymile.permissions.PermissionRequest
import software.ralf.storymile.permissions.PermissionState
import software.ralf.storymile.permissions.RequestPolicy
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.PodcastEnclosure
import software.ralf.storymile.podcast.PodcastEpisode
import software.ralf.storymile.workers.WorkKey
import software.ralf.storymile.workers.WorkRequest
import software.ralf.storymile.workers.WorkScheduler
import software.ralf.storymile.workers.Worker

class DownloadWorkTest {
  private val policy = DownloadPreferences.State(isLoaded = true, wifiAvailable = true)
  private val source = FakeDownloadRepository(state(Status.Pending))
  private val gate = FakeDownloadGate()
  private val preferences =
    object : DownloadPreferences {
      override val state = MutableStateFlow(policy)

      override fun setWifiOnly(enabled: Boolean) {
        state.value = state.value.copy(wifiOnly = enabled)
      }

      override fun setAutomaticQueue(enabled: Boolean) = error("Unexpected change")
    }

  @Test
  fun `startup keeps the persisted job until the account and its downloads are ready`() {
    val restored = state(Status.Pending)
    assertThat(DownloadWork.from(State(), Access.ENABLED, policy)).isNull()
    assertThat(DownloadWork.from(restored, Access.ENABLED, DownloadPreferences.State())).isNull()
    assertThat(DownloadWork.from(restored, Access.LOCKED, policy)?.request).isNull()
    assertThat(DownloadWork.from(restored, Access.ENABLED, policy)?.request?.manualIds)
      .isEqualTo(setOf(1L))
  }

  @Test
  fun `a lost Wi-Fi route retains the job but stops reporting active downloads`() {
    val active = state(Status.Downloading(bytes = 5, total = 10))
    val cellular = policy.copy(wifiAvailable = false)
    val waiting = DownloadWork.from(active, Access.ENABLED, cellular)
    assertThat(waiting?.request?.wifiOnly).isEqualTo(true)
    assertThat(waiting?.progress).isNull()
    val allowed = DownloadWork.from(active, Access.ENABLED, cellular.copy(wifiOnly = false))
    assertThat(allowed?.progress?.percent).isEqualTo(50)
  }

  @Test
  fun `the notification combines active bytes and excludes queued and finished episodes`() {
    val active =
      state(
        Status.Downloading(bytes = 1, total = 2),
        Status.Downloading(bytes = 2, total = 8),
        Status.Pending,
        Status.Complete(100),
        Status.Failed(DownloadFailure.NETWORK),
      )
    val work = DownloadWork.from(active, Access.ENABLED, policy)
    assertThat(work?.progress).isEqualTo(DownloadWork.Progress(count = 2, percent = 30))
    val done = state(Status.Complete(100), Status.Failed(DownloadFailure.NETWORK))
    assertThat(DownloadWork.from(done, Access.ENABLED, policy)?.request).isNull()
  }

  @Test
  fun `one unknown size makes the notification indeterminate`() {
    val active =
      state(Status.Downloading(bytes = 1, total = 2), Status.Downloading(bytes = 2, total = null))
    assertThat(DownloadWork.from(active, Access.ENABLED, policy)?.progress)
      .isEqualTo(DownloadWork.Progress(count = 2, percent = null))
  }

  @Test
  fun `only new manual requests promote the job`() {
    val requested = state(Status.Pending)
    val automatic =
      requested.copy(downloads = requested.downloads.map { it.copy(automatic = true) })
    val background =
      checkNotNull(DownloadWork.from(automatic, Access.ENABLED, policy.copy(automaticQueue = true)))
    assertThat(background.request?.manualIds).isEqualTo(emptySet())
    assertThat(DownloadWork.from(automatic, Access.ENABLED, policy)?.request).isNull()
    val manual = checkNotNull(DownloadWork.from(requested, Access.ENABLED, policy))
    val locked = checkNotNull(DownloadWork.from(requested, Access.LOCKED, policy))
    assertThat(background.isNewManualRequest(DownloadWork())).isFalse()
    assertThat(manual.isNewManualRequest(null)).isFalse()
    assertThat(manual.isNewManualRequest(locked)).isFalse()
    assertThat(manual.isNewManualRequest(background)).isTrue()
    assertThat(manual.isNewManualRequest(manual)).isFalse()
  }

  @Test
  fun `scheduling follows requests and network policy without reacting to progress`() =
    runTestWithScope { scope ->
      val scheduled = mutableListOf<WorkRequest>()
      val cancelled = mutableListOf<WorkKey>()
      val scheduler =
        object : WorkScheduler {
          override fun schedule(request: WorkRequest) {
            scheduled += request
          }

          override fun cancel(key: WorkKey) {
            cancelled += key
          }
        }
      source.setState(State())
      scope.register(DownloadWorkObserver(work(), scheduler))
      runCurrent()
      assertThat(scheduled).isEqualTo(emptyList())
      assertThat(cancelled).isEqualTo(emptyList())

      source.setState(state(Status.Pending))
      runCurrent()
      val restored =
        WorkRequest(
          key = WorkKey(DownloadWorker.KEY),
          network = WorkRequest.Network.WIFI,
          expedited = false,
        )
      assertThat(scheduled).isEqualTo(listOf(restored))

      val active = Status.Downloading(bytes = 5, total = 10)
      source.setState(state(active))
      runCurrent()
      source.setState(state(active, Status.Pending))
      runCurrent()
      val manual = restored.copy(expedited = true)
      assertThat(scheduled).isEqualTo(listOf(restored, manual))

      preferences.setWifiOnly(false)
      runCurrent()
      assertThat(scheduled.last()).isEqualTo(restored.copy(network = WorkRequest.Network.CONNECTED))
      gate.setAccess(Access.LOCKED)
      runCurrent()
      assertThat(cancelled).isEqualTo(listOf(restored.key))
    }

  @Test
  fun `active transfers cancel the retry timeout until the repository finishes`() = runTest {
    val worker: Worker = DownloadWorker(work())
    val attempt = async { worker.run() }
    advanceTimeBy(10.seconds)
    source.setState(state(Status.Downloading(bytes = 1, total = 10)))
    advanceTimeBy(30.seconds)
    assertThat(attempt.isCompleted).isFalse()

    source.setState(state(Status.Complete(10)))
    assertThat(attempt.await()).isEqualTo(Worker.Result.SUCCESS)
  }

  @Test
  fun `a lost default route retries without restarting transfers`() = runTest {
    val active = state(Status.Downloading(bytes = 1, total = 10))
    source.setState(active)
    val worker: Worker = DownloadWorker(work())
    val attempt = async { worker.run() }
    runCurrent()
    preferences.state.value = policy.copy(wifiAvailable = false)
    advanceTimeBy(10.seconds)
    assertThat(attempt.isCompleted).isFalse()
    assertThat(attempt.await()).isEqualTo(Worker.Result.RETRY)
    assertThat(source.state.value).isEqualTo(active)
  }

  @Test
  fun `permission is requested only during active work and withdrawn on access loss`() =
    runTestWithScope { scope ->
      val grant = MutableStateFlow(PermissionState.NOT_GRANTED)
      val requests = mutableListOf<RequestPolicy>()
      val permissions =
        object : PermissionRepository {
          override fun state(permission: Permission) = grant

          override fun request(permission: Permission, policy: RequestPolicy): PermissionRequest {
            assertThat(permission).isEqualTo(Permission.NOTIFICATIONS)
            requests += policy
            return PermissionRequest { requests.remove(policy) }
          }
        }
      scope.register(DownloadPermissionObserver(work(), permissions))
      runCurrent()
      assertThat(requests).isEqualTo(emptyList())

      source.setState(state(Status.Downloading(bytes = 10, total = null)))
      runCurrent()
      assertThat(requests).isEqualTo(listOf(RequestPolicy.ASK_ONCE))

      gate.setAccess(Access.LOCKED)
      runCurrent()
      assertThat(requests).isEqualTo(emptyList())
    }

  private fun TestScope.work() =
    DownloadWorkState(
      repository = source,
      gate = gate,
      preferences = preferences,
      scope = backgroundScope,
    )

  private fun state(vararg statuses: Status) =
    State(
      isLoading = false,
      downloads =
        statuses.mapIndexed { index, status ->
          val id = index.toLong() + 1
          Download(
            id = id,
            automatic = false,
            status = status,
            episode =
              EpisodeSnapshot(
                feedUrl = "https://example.test/feed",
                podcastTitle = "Show",
                artworkUrl = null,
                episode =
                  PodcastEpisode(
                    id = "id-$id",
                    title = "Episode $id",
                    description = null,
                    author = null,
                    artworkUrl = null,
                    publishedAt = null,
                    duration = null,
                    enclosure =
                      PodcastEnclosure(
                        url = "https://example.test/$id.mp3",
                        type = "audio/mpeg",
                        length = null,
                      ),
                  ),
              ),
          )
        },
    )
}
