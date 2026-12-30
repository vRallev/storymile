package software.ralf.storymile.downloads

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isTrue
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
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
  private val policy =
    DownloadPreferences.State(isLoaded = true, network = DownloadPreferences.Network.WIFI)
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
    val cellular = policy.copy(network = DownloadPreferences.Network.OTHER)
    val waiting = DownloadWork.from(active, Access.ENABLED, cellular)
    assertThat(waiting?.request?.wifiOnly).isEqualTo(true)
    assertThat(waiting?.progress).isNull()
    val allowed = DownloadWork.from(active, Access.ENABLED, cellular.copy(wifiOnly = false))
    assertThat(allowed?.progress?.count).isEqualTo(1)
  }

  @Test
  fun `two active and two queued episodes count as four downloads`() {
    val active =
      state(
        Status.Pending,
        Status.Pending,
        Status.Downloading(bytes = 1, total = 2),
        Status.Downloading(bytes = 2, total = 8),
        Status.Retrying(Instant.DISTANT_FUTURE),
        Status.WaitingForStorage,
        Status.Complete(100),
        Status.Failed(DownloadFailure.NETWORK),
      )
    val batch =
      DownloadWork.from(active, Access.ENABLED, policy)?.progress as DownloadProgress.Batch
    assertThat(batch.count).isEqualTo(4)
    assertThat(batch.queuedCount).isEqualTo(2)
    assertThat(batch.active.map { it.title to it.percent })
      .isEqualTo(listOf("Episode 4" to 25, "Episode 3" to 50))
    assertThat(batch.artworkUrl).isEqualTo("https://example.test/4.jpg")
    assertThat(batch.queuedTitles).isEqualTo(listOf("Episode 2", "Episode 1"))

    // A queue batch displays the same requests oldest first. The notification stays in sync.
    val queued =
      active.copy(downloads = active.downloads.reversed().map { it.copy(automatic = true) })
    assertThat(
        DownloadWork.from(queued, Access.ENABLED, policy.copy(automaticQueue = true))?.progress,
      )
      .isEqualTo(batch)

    val done = state(Status.Complete(100), Status.Failed(DownloadFailure.NETWORK))
    assertThat(DownloadWork.from(done, Access.ENABLED, policy)?.request).isNull()
  }

  @Test
  fun `one unknown size leaves other percentages visible`() {
    val active =
      state(Status.Downloading(bytes = 1, total = 2), Status.Downloading(bytes = 2, total = null))
    val batch =
      DownloadWork.from(active, Access.ENABLED, policy)?.progress as DownloadProgress.Batch
    assertThat(batch.active.map { it.percent }).isEqualTo(listOf(null, 50))
  }

  @Test
  fun `the last episode shows its own size and artwork even when the total is unknown`() {
    fun remaining(total: Long?): DownloadProgress.Single {
      val last = state(Status.Complete(10), Status.Downloading(bytes = 34_000_000, total = total))
      return DownloadWork.from(last, Access.ENABLED, policy)?.progress as DownloadProgress.Single
    }

    val known = remaining(50_000_000)
    assertThat(known.percent).isEqualTo(68)
    assertThat(known.total).isEqualTo("50 MB")
    val unknown = remaining(null)
    assertThat(unknown.percent).isNull()
    assertThat(unknown.total).isNull()
    assertThat(unknown.downloaded).isEqualTo("34 MB")
    assertThat(unknown.artworkUrl).isEqualTo("https://example.test/2.jpg")
  }

  @Test
  fun `a mixed batch keeps the earliest manual requests even when they arrive last`() {
    val active = Status.Downloading(bytes = 1, total = 10)
    val rows =
      state(*Array(10) { Status.Pending }).downloads.map {
        it.copy(
          automatic = it.id > 6,
          status = if (it.id == 9L || it.id == 4L) active else Status.Pending,
        )
      }
    val batch = DownloadProgress.from(rows) as DownloadProgress.Batch
    assertThat(batch.active.map { it.title }).isEqualTo(listOf("Episode 7", "Episode 2"))
    assertThat(batch.queuedTitles).isEqualTo(listOf("Episode 10", "Episode 9", "Episode 8"))
    assertThat(batch.queuedCount).isEqualTo(8)
  }

  @Test
  fun `long queues count all eligible requests and show the next manual downloads first`() {
    val pending =
      state(
        Status.Pending,
        Status.Pending,
        Status.Pending,
        Status.Pending,
        Status.Pending,
        Status.Pending,
        Status.Downloading(bytes = 1, total = 2),
      )
    val mixed = pending.copy(downloads = pending.downloads.map { it.copy(automatic = it.id == 2L) })
    val manual =
      DownloadWork.from(mixed, Access.ENABLED, policy)?.progress as DownloadProgress.Batch
    assertThat(manual.count).isEqualTo(6)
    assertThat(manual.queuedTitles.size).isEqualTo(5)
    val all =
      DownloadWork.from(mixed, Access.ENABLED, policy.copy(automaticQueue = true))?.progress
        as DownloadProgress.Batch
    assertThat(all.queuedCount).isEqualTo(6)
    assertThat(all.queuedTitles)
      .isEqualTo(listOf("Episode 5", "Episode 4", "Episode 3", "Episode 2"))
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
  fun `backoff keeps the job and resuming does not expedite another request`() = runTest {
    val work = work()
    val worker: Worker = DownloadWorker(work)
    source.setState(state(Status.Retrying(Instant.DISTANT_FUTURE)))
    assertThat(worker.run()).isEqualTo(Worker.Result.RETRY)
    val waiting = checkNotNull(work.state.value)
    assertThat(waiting.progress).isNull()

    source.setState(state(Status.Downloading(bytes = 1, total = 10)))
    runCurrent()
    val resumed = checkNotNull(work.state.value)
    assertThat(resumed.isNewManualRequest(waiting)).isFalse()
  }

  @Test
  fun `a lost default route retries without restarting transfers`() = runTest {
    val active = state(Status.Downloading(bytes = 1, total = 10))
    source.setState(active)
    val worker: Worker = DownloadWorker(work())
    val attempt = async { worker.run() }
    runCurrent()
    preferences.state.value = policy.copy(network = DownloadPreferences.Network.OTHER)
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
          val number = index + 1
          Download(
            // Individual requests appear newest first. Episode numbers follow the list.
            id = (statuses.size - index).toLong(),
            automatic = false,
            status = status,
            episode =
              EpisodeSnapshot(
                feedUrl = "https://example.test/feed",
                podcastTitle = "Show",
                artworkUrl = "https://example.test/$number.jpg",
                episode =
                  PodcastEpisode(
                    id = "id-$number",
                    title = "Episode $number",
                    description = null,
                    author = null,
                    artworkUrl = null,
                    publishedAt = null,
                    duration = null,
                    enclosure =
                      PodcastEnclosure(
                        url = "https://example.test/$number.mp3",
                        type = "audio/mpeg",
                        length = null,
                      ),
                  ),
              ),
          )
        },
    )
}
